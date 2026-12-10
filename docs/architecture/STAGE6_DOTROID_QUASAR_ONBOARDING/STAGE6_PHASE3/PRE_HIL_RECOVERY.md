# Stage 6 — Pre-HIL Recovery Campaign Evidence

**Date:** 2026-12-10  
**Prior verdict:** `STAGE6_PRE_HIL_READINESS_PARTIAL_WITH_BLOCKERS`  
**Physical MP45P:** NOT performed

## Updated verdict

**`STAGE6_PRE_HIL_RECOVERY_PARTIAL_PASS_WITH_REMAINING_PORTAL_GAP`**

Nest + BFF restored; LAB enrollment/manifest/receipt demonstrated for exact APK; install-path **signer pin enforcement** added and tested. Portal authenticated receipt UI path still incomplete. BFF git provenance blocker preserved.

---

## Agent 3 — Signer enforcement (closed)

### Finding
`PdsInstallPathGate` previously extracted `signer_cert_sha256` from claims but **did not compare** them to APK archive certificates. `PackageSignatureValidator` hardcodes a non-LAB Dotoid hash and is **not** on the PDS install path.

### Fix
- Mandatory pin presence (`SIGNER_PIN_MISSING`)
- Readable archive certs (`SIGNER_UNREADABLE`)
- Match against pins (`SIGNER_MISMATCH`)
- `InstallVerificationEngine` extracts archive cert SHA-256 and passes into the gate
- GateB1 pin `daf21d20…` accepted by comparator; wrong signer rejected

### Tests
`PdsInstallPathGateTest` **14/14 PASS** (XML preserved). Includes GateB1 mismatch/unreadable/pin comparator cases.

---

## Agent 1 — Nest / BFF / enroll / manifest / receipt

### Nest boot hang diagnosis
| Observation | Detail |
|---|---|
| Symptom | Appeared hung after `AppModule dependencies initialized` |
| Root cause | **CPU-bound Nest route/controller registration** (not a hard deadlock). Process used high CPU for ~7 minutes before `RoutesResolver` / `successfully started` |
| Redis | Cleared for isolate; Redis was **not** the primary blocker |
| Resolution | Allow long boot; Nest reached listen on `127.0.0.1:3410` |
| Health | `GET /health` → **200** |
| Keys | `GET /api/v1/device/pds/keys` → **200** |

### BFF
| Item | Result |
|---|---|
| Env | Created local LAB `.env.p1f.local` (synthetic; not for commit/prod) |
| Listen | `http://127.0.0.1:3081` |
| Health | `{"ok":true,...,"dotroid_tenant_sor":true}` |
| Provenance | **BLOCKED / DOCUMENTED** (no `.git` on `_wt_stage6_bff`) — preserved |

### Disposable enrollment + ES256 manifest for exact LAB APK
Script: `iips-pay/scripts/stage6-prehil-lab-manifest-demo.ts`  
Artifact: `STAGE6_PHASE3/test-results/prehil-lab-manifest-demo.json`

| Field | Value |
|---|---|
| device_id | `1554cc69-ca30-4b05-9a8d-c22e043428f2` |
| tenant_id | `aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa` |
| lifecycle | `REGISTERED` |
| package_name | `com.iips.dotroid` |
| apk_sha256 | `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2` |
| signer_cert_sha256 | `daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097` |
| version codes | min/target **2** |
| manifest_id | `mfs-doc-23577c5c-9b15-4577-9354-e73b79b7ccc2` |

LAB override gated by `STAGE6_LAB_MANIFEST_OVERRIDE=1` (+ package/hash/signer env) in `pds-provisioning-manifest.service.ts`.

### Durable receipt
Inserted + re-read from `pds_manifest_status` on `quasar_p1f`:

| id | state | package | signer |
|---|---|---|---|
| 1 | APPLIED | com.iips.dotroid | daf21d20… |

### Suites
- `pds-device-identity-and-manifest.spec` **6/6 PASS**
- `dotroid-s2s.guard.spec` **3/3 PASS** (prior)

---

## Agent 2 — Portal

| Item | Result |
|---|---|
| Vitest failure root cause | `vitest` / deps missing (`Cannot find module 'vitest/config'`) |
| Fix | `npm install` in `iips-admin` |
| Vitest run | **10/10 PASS** (`lib/pos-inventory/validation.test.ts`) — only test file present |
| Authenticated Portal receipt UI | **NOT_RUN / GAP** — BFF `/api/v1/pos/devices` requires session; no dedicated receipt read surface wired this campaign |
| Geofence SHADOW | Preserved (TenantJwt-only mutations; prior evidence) |
| Tenant isolation | S2S unit tests PASS; greenfield 409 behavior preserved in prior P1F |

---

## Remaining blockers before physical HIL

1. Portal/BFF authenticated receipt visibility end-to-end (session login → status surface).  
2. Nest HTTP path re-issue of LAB-overridden manifest after restart with `STAGE6_LAB_*` env loaded in the long-lived Nest process (demo used in-process LAB services + durable DB).  
3. BFF git provenance still documented blocker.  
4. Explicit MP45P H2+ authorization.

---

## Explicit non-claims

- Not full Phase 3 E2E Portal UX  
- Not physical HIL  
- Not production ready  
