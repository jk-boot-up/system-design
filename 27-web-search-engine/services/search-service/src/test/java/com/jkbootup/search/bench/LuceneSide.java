package com.jkbootup.search.bench;

import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;

/** The same pages in Lucene, cut into words by our analyzer, so that only the index and the search differ. */
public final class LuceneSide implements AutoCloseable {
    public record Scored(long pageId, double score) { }

    private final ByteBuffersDirectory dir = new ByteBuffersDirectory();
    private final DirectoryReader reader;
    private final IndexSearcher searcher;

    public LuceneSide(List<PageDoc> docs) throws IOException {
        IndexWriterConfig conf = new IndexWriterConfig().setSimilarity(new BM25Similarity(1.2f, 0.75f));
        try (IndexWriter w = new IndexWriter(dir, conf)) {
            for (PageDoc d : docs) {
                Document doc = new Document();
                doc.add(new StoredField("id", d.pageId()));
                doc.add(new TextField("text", new Words(Analyzer.analyze(d.title() + " " + d.body()).iterator())));
                doc.add(new StoredField("url", d.url()));
                doc.add(new StoredField("title", d.title()));
                doc.add(new StoredField("body", d.body()));
                w.addDocument(doc);
            }
            w.forceMerge(1);
        }
        reader = DirectoryReader.open(dir);
        searcher = new IndexSearcher(reader);
        searcher.setSimilarity(new BM25Similarity(1.2f, 0.75f));
        searcher.setQueryCache(null);                            // compare searching, not remembering
    }

    public List<Scored> any(List<String> terms, int k) throws IOException { return run(terms, k, BooleanClause.Occur.SHOULD); }
    public List<Scored> all(List<String> terms, int k) throws IOException { return run(terms, k, BooleanClause.Occur.MUST); }

    private List<Scored> run(List<String> terms, int k, BooleanClause.Occur occur) throws IOException {
        BooleanQuery.Builder b = new BooleanQuery.Builder();
        for (String t : terms.stream().distinct().toList()) b.add(new TermQuery(new Term("text", t)), occur);
        ScoreDoc[] hits = searcher.search(b.build(), k).scoreDocs;
        java.util.ArrayList<Scored> out = new java.util.ArrayList<>(hits.length);
        for (ScoreDoc h : hits) out.add(new Scored(searcher.storedFields().document(h.doc, java.util.Set.of("id")).getField("id").numericValue().longValue(), h.score));
        return out;
    }

    public long bytes() throws IOException { long n = 0; for (String f : dir.listAll()) n += dir.fileLength(f); return n; }

    @Override public void close() throws IOException { reader.close(); dir.close(); }

    private static final class Words extends TokenStream {
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
        private final Iterator<Token> tokens;

        Words(Iterator<Token> tokens) { this.tokens = tokens; }

        @Override public boolean incrementToken() {
            if (!tokens.hasNext()) return false;
            clearAttributes();
            term.append(tokens.next().term());
            return true;
        }
    }
}
