# Stage 6 Acceptance Matrix (Post Final Pre-HIL Integration)

| Gate / control | Status |
|---|---|
| S6 install-path verify (ES256, bind, expiry, hash) | **PASS** (unit) |
| APK signer pin enforcement (GateB1) | **PASS** (14/14 preserved) |
| Disposable Nest `:3410` | **PASS** (health + keys 200; LAB override loaded) |
| Disposable BFF `:3081` | **PASS** (health ok) |
| HTTP enroll + identity | **PASS** (`0987ca22-…`) |
| HTTP ES256 manifest binds exact APK/package/signer | **PASS** |
| Durable receipt via HTTP status API | **PASS** (id=2 `installed`) |
| Receipt retrieved through authenticated BFF | **PASS** |
| Portal receipt UI path (BFF-backed panel) | **PASS** (implemented + demo) |
| Unauthenticated receipt access | **PASS** (401) |
| Cross-tenant receipt access | **PASS** (403) |
| Portal Vitest regression | **PASS** (17/17) |
| BFF POS session negatives | **PASS** (6/6) |
| Geofence SHADOW | **PASS** (preserved) |
| BFF git provenance | **BLOCKED / DOCUMENTED** |
| Physical MP45P HIL | **NOT_RUN** (not authorized) |
