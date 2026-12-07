# 07 State diagrams
**A trip**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
Cancel after IN_PROGRESS → 409. **Exclusivity**, enforced by the database not the code: `one_active_trip_per_driver` (OFFERED, ACCEPTED, IN_PROGRESS) and `one_active_trip_per_rider` (SEARCHING … IN_PROGRESS).
**A driver (in Redis)**: `Offline` → `Available` (updates with available=true) → `Busy` (has an active trip: not advertised) → `Available`; silent for 30 s → not matched; 2 min → gone.
