# Stage 6 — Pre-HIL Readiness Evidence (Agent 3)

**Date:** 2026-12-10  
**Authorization:** Pre-HIL readiness + evidence consolidation only  
**Physical MP45P install/enroll/HIL:** **NOT performed** (STOP — needs separate approval)

## Interim verdict

**`STAGE6_PRE_HIL_READINESS_PARTIAL_WITH_BLOCKERS`**

Install-path verifier + LAB APK identity evidence are ready. Live disposable Nest/BFF enrollment→manifest→receipt demo did **not** complete this session.

---

## A. Install-path / APK evidence

### Intended HIL APK (LAB-signed)

| Field | Value |
|---|---|
| Path | `C:\dev\Dotroid-phase-1d\app\build\outputs\apk\launcher\release\app-launcher-release.apk` |
| Build variant | `launcherRelease` |
| Package | `com.iips.dotroid` |
| versionName | `1.0.1` |
| versionCode | `2` |
| minSdk / targetSdk | 26 / 34 |
| APK SHA-256 | `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2` |
| Signer DN | `CN=Dotroid PDS LAB Release GateB1, OU=LAB-ONLY, O=Dotroid, L=Lab, ST=NA, C=NG` |
| Signer cert SHA-256 | `daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097` |

**Rejected as HIL candidate:** `_wt_stage6_dotroid\app-launcher-release.apk` — different signer (`CN=Dotoid…`, cert SHA-256 `7a9ff20e…`), not LAB GateB1.

**On-device (read-only, Wave 0 / this session):** `com.iips.dotroid` 1.0.1 / vc=2, lastUpdateTime `2026-12-10 02:31:09` — correlates with LAB APK mtime `02:30:07`. PackageSignatures short token `f7622172` (PM dump). **No reinstall performed.**

### Manifest claim match

| Check | Result |
|---|---|
| Install-path gate binds verified claims → `package_name` + `apk_sha256` | **PASS** — `PdsInstallPathGateTest` 11/11 |
| Golden SPEC-04 vectors exercise ES256 + device/tenant/expiry/sig negatives | **PASS** |
| Live Quasar-issued manifest claiming APK SHA-256 `fc586649…` for `com.iips.dotroid` | **NOT_RUN** — disposable Nest did not reach listen |

### Fail-closed legacy paths

| Path | Status |
|---|---|
| `InstallVerificationEngine.validateApk(…, expectedHash?)` | `@Deprecated(ERROR)` / always rejects |
| `PackageInstallManager.installPackage(…, expectedHash?)` | `@Deprecated(ERROR)` / rejects |
| Blank/missing `manifestJws` | Rejected (tests + code) |
| App Pocket install without JWS | UI blocked |

### Preserved test artifacts

Under `STAGE6_PHASE3/test-results/`:

- `TEST-com.iips.launcher.security.pds.PdsInstallPathGateTest.xml` (11 tests, 0 failures)
- `TEST-com.iips.launcher.security.pds.PdsPhase1CEnrollmentAndManifestTest.xml`
- `PdsInstallPathGateTest-full-output.txt` (Gradle BUILD SUCCESSFUL)

Command:

```text
JAVA_HOME=C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot
.\gradlew.bat :app:testLauncherDebugUnitTest --tests com.iips.launcher.security.pds.PdsInstallPathGateTest --tests com.iips.launcher.security.pds.PdsPhase1CEnrollmentAndManifestTest --no-daemon
```

---

## B. Quasar / BFF readiness

### Disposable infrastructure observed

| Component | Status |
|---|---|
| `stage6_p1f_pg` `127.0.0.1:55692` | **UP** |
| `stage6_p1f_redis` `127.0.0.1:56380` | **UP** |
| Quasar Nest `127.0.0.1:3410` (P1F `.env.p1f.local`) | **BLOCKED this session** — boot reached `AppModule` then hung; never bound `:3410`; process stopped |
| BFF `127.0.0.1:3081` | **NOT_STARTED** — `_wt_stage6_bff` has no loadable `.env` / `.bff-vault-p1f\.env` (vault contains sessions only) |
| Shared `quasar-postgres:5435` / host `:3000` | **Not used** for Stage 6 HIL |

### Contracts (from Agent 1 LAB doc — verified in code / prior P1F evidence)

Base (when Nest up): `http://127.0.0.1:3410/api/v1`

| Operation | Path | Auth |
|---|---|---|
| PDS enroll challenge | `POST /device/pds/enroll/challenge` | enrollment token |
| PDS enroll verify | `POST /device/pds/enroll/verify` | signed challenge |
| Manifest fetch | `GET /device/pds/manifest` | device signature |
| Receipt / status | `POST /device/pds/manifest/status` | device signature → durable `pds_manifest_status` |
| Fleet read (Portal/BFF) | `GET /tenant-portal/pos-fleet/devices` | Dotroid S2S |

### Live disposable enrollment / manifest / receipt

| Step | Result |
|---|---|
| LAB enrollment (disposable identity) | **NOT_RUN** (Nest not listening) |
| Manifest retrieval | **NOT_RUN** |
| Receipt durable + Portal visible | **NOT_RUN** this session; prior P1F/P1G docs claim durable store when Nest up |

### BFF source provenance

**BLOCKER preserved (not resolved):** `_wt_stage6_bff` has **no `.git`**; claimed source `Dotroid_Web_Backend` has weak/no revision SHA. See `STAGE6_P1G/P1G_BFF_SOURCE_GOVERNANCE.md`. Status remains **BLOCKED / DOCUMENTED**.

---

## C. Integrated regression

| Suite | Result |
|---|---|
| Android `PdsInstallPathGateTest` | **11/11 PASS** |
| Android `PdsPhase1CEnrollmentAndManifestTest` | **PASS** (same Gradle run) |
| Quasar `dotroid-s2s.guard.spec` | **3/3 PASS** |
| Quasar broader pattern (pos-fleet/telemetry/heartbeat) | **1 suite PASS, 1 skipped** (env/fixture dependent) |
| EE `ee-provisioning:test` (Stage 5 WT) | **BUILD SUCCESSFUL** (UP-TO-DATE) |
| Portal vitest | **NOT_RUN** — `vitest.config.ts` failed to load in this session |

### Security posture checks

| Control | Evidence | Result |
|---|---|---|
| No signature bypass on install path | Unit tests + deprecated legacy APIs | **PASS (code)** |
| Cross-tenant / S2S guard | `dotroid-s2s.guard.spec` 3/3; pos-fleet S2S vs JWT split in controller | **PASS (unit)** |
| Geofence non-enforcing / SHADOW | Controller: GET geofence S2S-or-JWT (SHADOW); PUT/DELETE **TenantJwtGuard only**; prior Agent2 `POS_GEOFENCE_DISABLED` Portal evidence | **PASS (code + prior)** — live Portal UI not re-run |
| Replay / unauthorized mutation | Prior P1F nonce durable mode evidence; not re-proven live this session | **PARTIAL** |

---

## D. Changed files / worktree status (Agent 3 Dotroid)

**Branch:** `stage6/dotroid-quasar-onboarding` @ `7df80d87773f877d76b26066a20419230d5c91be`

Modified/added (install-path slice; uncommitted):

- `PdsInstallPathGate.kt` (new)
- `InstallVerificationEngine.kt`
- `PackageInstallManager.kt`
- `StagedInstallEngine.kt`
- `RolloutManager.kt`
- `AppPocketActivity.kt`
- `PdsInstallPathGateTest.kt` (new)
- `PdsHttpEnrollmentTransportEnvelopeTest.kt` (ConfigService stubs)
- `docs/architecture/STAGE6_DOTROID_QUASAR_ONBOARDING/**`

Quasar Stage 6 @ `a460777…` remains dirty with Agent 1/2 work — **not modified by this pre-HIL pass beyond docs/test-results**.

**No commits / pushes / merges / tags.**

---

## Remaining blockers before physical HIL

1. Disposable Nest must fully start and listen on `127.0.0.1:3410`.  
2. BFF env + process for Portal receipt path (or alternate agreed query).  
3. LAB enrollment token + disposable identity seed in `quasar_p1f`.  
4. Quasar-issued ES256 manifest with `package_name=com.iips.dotroid` and `apk_sha256=fc586649…` (+ LAB signer pin).  
5. BFF git provenance remains documented blocker (non-blocking for LAB HIL if operational BFF runs).  
6. Explicit programme approval for MP45P H2+.

---

## Explicit non-claims

- Not `STAGE6_PHASE3_AND_HIL_COMPLETE_WITH_EVIDENCE`  
- Not production ready  
- No MP45P install/enroll/reboot/wipe/DO  
- No payments / EMV / production credentials  
