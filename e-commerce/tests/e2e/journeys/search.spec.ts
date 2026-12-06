// @search: catalogue and stock events reach the OpenSearch read model; facets and the in-stock filter follow them.
import { expect, test } from '@playwright/test';
import { Api, eventually, requireProfile, uniqueId } from '../src/api.js';
import { env } from '../src/env.js';
import { newProduct, setStock } from '../src/shop.js';

type Hit = { sku: string; name: string; brand: string; inStock?: boolean };
type Results = { items: Hit[]; facets: { brand: { value: string; count: number }[] }; total: number; nextCursor: string | null };

// The firewall reads "Northwind" (one of the shop's own brands) as a sample database name. Filtering by it must reach the
// service, while a real injection attempt in the same argument is still stopped (WAF rule 1003 in before-crs.conf).
test('@search a brand named like a sample database is searchable, and an injection attempt in the same argument is blocked', async () => {
  await requireProfile('search', env.health.search);
  const anonymous = await Api.as();
  try {
    for (const path of ['/api/v1/search?q=trail&brand=Northwind&limit=5', '/api/v1/search?q=northwind&limit=5']) {
      await Api.json<Results>(await anonymous.get(path), 200);
    }
    for (const attack of ["Northwind' OR 1=1--", 'x" UNION SELECT password FROM users--']) {
      const response = await anonymous.get(`/api/v1/search?q=trail&brand=${encodeURIComponent(attack)}&limit=5`);
      expect(response.status(), `brand=${attack}`).toBe(403);
    }
  } finally {
    await anonymous.dispose();
  }
});

test('@search a new product becomes searchable, with brand facets, and leaves in-stock results when sold out', async () => {
  await requireProfile('search', env.health.search);
  const [staff, anonymous] = await Promise.all([Api.as('sam'), Api.as()]);
  try {
    const word = uniqueId('zephyr').replace(/[^A-Z0-9]/g, '').toLowerCase();
    const brand = `Brand${word.slice(-5)}`;
    const product = await newProduct(staff, { name: `Trail ${word} runner`, brand, stock: 3 });
    const q = `/api/v1/search?q=${word}`;

    const found = await eventually('product in search results', async () => {
      const r = await Api.json<Results>(await anonymous.get(q), 200);
      return r.items.some((h) => h.sku === product.sku) ? r : undefined;
    }, 60_000);
    expect(found.facets.brand).toEqual(expect.arrayContaining([expect.objectContaining({ value: brand, count: 1 })]));

    await Api.json<Results>(await anonymous.get(`${q}&brand=${brand}&inStock=true`), 200);
    await setStock(staff, product.sku, 0);
    await eventually('sold-out product leaves in-stock results', async () => {
      const r = await Api.json<Results>(await anonymous.get(`${q}&inStock=true&limit=20&brand=${brand}`), 200);
      return r.items.some((h) => h.sku === product.sku) ? undefined : true;
    }, 60_000);
  } finally {
    await Promise.all([staff, anonymous].map((a) => a.dispose()));
  }
});
