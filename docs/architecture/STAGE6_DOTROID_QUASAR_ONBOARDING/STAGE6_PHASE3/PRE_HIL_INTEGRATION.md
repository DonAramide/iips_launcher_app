# Stage 6 — Final Pre-HIL Integration Campaign Evidence

**Date:** 2026-12-10  
**Prior verdict:** `STAGE6_PRE_HIL_RECOVERY_PARTIAL_PASS_WITH_REMAINING_PORTAL_GAP`  
**Physical MP45P:** NOT performed

## Updated verdict

**`STAGE6_PRE_HIL_INTEGRATION_PASS_AWAITING_HIL_AUTH`**

HTTP enrollment/manifest/receipt against long-lived Nest with LAB override; authenticated BFF receipt visibility with negatives; Portal Vitest including receipt auth boundaries; signer enforcement preserved. BFF git provenance remains documented blocker. Physical HIL not authorized.

---

## Agent 1 — Nest / BFF / HTTP enroll / manifest / receipt

| Check | Result |
|---|---|
| Nest boot | Full route registration; `successfully started` |
| `GET /health` | **200** |
| `GET /api/v1/device/pds/keys` | **200** |
| `STAGE6_LAB_*` in Nest process | **Loaded** (`LAB_OVERRIDE=1 PKG=com.iips.dotroid`) |
| HTTP enroll challenge+verify | **PASS** device `0987ca22-3306-431b-957e-349dc0d5759f` |
| HTTP `GET /device/pds/manifest` | **PASS** ES256; binds exact APK |
| HTTP `POST /device/pds/manifest/status` | **201** durable row id=2 state=`installed` |
| BFF `:3081` | **PASS** health ok |
| BFF provenance | **BLOCKED / DOCUMENTED** (no `.git`) |

### Exact APK bind (HTTP-issued)

| Field | Value |
|---|---|
| package_name | `com.iips.dotroid` |
| apk_sha256 | `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2` |
| signer_cert_sha256 | `daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097` |
| version codes | min/target **2** |
| manifest_id | `mfs-doc-8d44029c-dd14-4688-8587-4a1d97f2de97` |
| org/tenant | `aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa` |

Raw: `test-results/prehil-http-manifest-demo.json`

### LAB schema note

Disposable DB lacked Phase 1D.2 PDS child tables; applied `scripts/stage6-p1f-pds-durable-schema.sql` before HTTP enroll (idempotent).

---

## Agent 2 — Portal / BFF receipt path

| Check | Result |
|---|---|
| BFF `GET /api/v1/pos/devices/:id/manifest-receipt` | Implemented (session → S2S → Nest) |
| Nest `GET /tenant-portal/pos-fleet/devices/:id/manifest-receipt` | Implemented (tenant-scoped) |
| Portal client + panel | `pos-fleet-receipt.ts` + `DotroidManifestReceiptPanel` in device detail |
| Authenticated receipt | **200** via Dotroid SoR cookie session |
| Unauthenticated | **401** |
| Cross-tenant | **403** |
| Portal Vitest | **17/17 PASS** |
| BFF node:test POS suite | **6/6 PASS** (includes receipt 401) |

Raw: `test-results/prehil-bff-receipt-demo.json`

---

## Agent 3 — PDS/EE

| Check | Result |
|---|---|
| Signer enforcement tests | **14/14 preserved** (`PdsInstallPathGateTest`) |
| Install-path GateB1 pin | Enforced in `PdsInstallPathGate` (fail-closed) |
| HTTP manifest vs LAB APK | Matches hash/package/signer above |
| HIL checklist + recovery | `HIL_EVIDENCE_CHECKLIST.md` prepared |
| Physical MP45P | **NOT_RUN** |

---

## Explicit non-claims

- Not physical HIL  
- Not production ready  
- BFF source provenance still separately documented  
