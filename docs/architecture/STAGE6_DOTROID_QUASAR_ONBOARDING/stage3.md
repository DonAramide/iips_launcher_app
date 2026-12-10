# Stage 6 Phase 3 / MP45P HIL — Consolidated Evidence (stage3.md)

**Merged:** 2026-12-10
**Source:** Agent 3 Wave 0 Phase 3 + MP45P HIL markdown set
**Interim verdict:** `WAVE_0_COMPLETE_HIL_AND_PHASE3_BLOCKED`

## Table of contents

1. [WAVE0_STOP_REPORT](#section-1)
2. [PHASE3_ENVIRONMENT](#section-2)
3. [PHASE2_TRACK_5_PDS_EE](#section-3)
4. [PHASE3_INTEGRATION_SEQUENCE](#section-4)
5. [PHASE3_API_EVIDENCE](#section-5)
6. [PHASE3_WORKFLOW_RESULTS](#section-6)
7. [PHASE3_NEGATIVE_TESTS](#section-7)
8. [MP45P_PREFLIGHT](#section-8)
9. [MP45P_DEVICE_IDENTITY](#section-9)
10. [MP45P_ARTIFACT_INVENTORY](#section-10)
11. [MP45P_INSTALL_EVIDENCE](#section-11)
12. [MP45P_ENROLLMENT_EVIDENCE](#section-12)
13. [MP45P_MANIFEST_EVIDENCE](#section-13)
14. [MP45P_RECEIPT_EVIDENCE](#section-14)
15. [MP45P_NEGATIVE_TESTS](#section-15)
16. [MP45P_SECURITY_INSPECTION](#section-16)
17. [MP45P_FINAL_VERDICT](#section-17)
18. [STAGE6_FINAL_EXECUTIVE_REPORT](#section-18)
19. [STAGE6_FINAL_VERDICT](#section-19)

---

<a id="section-1"></a>

## Source: `WAVE0_STOP_REPORT.md`

# Wave 0 Stop Report — Agent 3 Stage 6

## Status

**WAVE_0_COMPLETE — HIL INSTALL BLOCKED PENDING PREREQUISITES**

No physical install, enrollment, reboot, wipe, Device Owner provisioning, or production operations were performed.

## Findings that block H2+

1. **Install-path gap (critical):** `PdsManifestVerifier` / `applyVerifiedManifest` are **not** called from `PackageInstallManager` / silent install path. Stage 5 already flagged wiring as optional follow-on. Phase 3 cannot claim “verification at actual installation decision point” until this is implemented and demonstrated.  
2. **LAB APK + signing custody:** not verified in Wave 0.  
3. **Disposable Quasar/BFF live endpoints:** P1F containers present; Agent 1/2 must confirm enrollment/manifest/receipt APIs for HIL.  
4. **Recovery procedure:** Gate E recovery exists; Stage 6 HIL-specific recovery must be explicitly adopted before install.

## Completed Wave 0 work

- Worktree / HEAD / dirty inventory  
- Stage 5 + Gate E evidence locations preserved and reviewed  
- Manifest verifier capability vs install-path call chain mapped  
- MP45P read-only identity: serial/model/API match  
- Package inventory including EE + Topwise adapter  
- Gate matrix note: track both S6-A…L and S6-A…O  
- Prerequisites report for HIL  

## Coordination asks

**Agent 1:** Confirm disposable Nest base URL, LAB TLS, enrollment token custody, manifest issue endpoint, receipt query. Provide LAB-signed PDS APK path + SHA-256 + expected signer.  

**Agent 2:** Confirm Portal surfaces for device status / receipts against disposable stack.  

**Programme owner:** Approve install-path remediation + HIL go/no-go after prerequisites 1–8,10 close.

## Next authorized action (not started)

Only after approval: implement install-path enforcement in isolated Stage 6 Dotroid WT → re-run Wave 0 verification → then H1–H9 under documented recovery.

---

<a id="section-2"></a>

## Source: `PHASE3_ENVIRONMENT.md`

# Stage 6 Phase 3 — Environment (Wave 0)

**Captured:** 2026-12-10  
**Operator:** Agent 3  
**Mode:** Read-only Wave 0 — **no installs / no device modifications performed**

## Authoritative worktrees

| Role | Path | Branch | HEAD | Dirty |
|---|---|---|---|---|
| Dotroid Stage 6 | `C:\dev\_wt_stage6_dotroid` | `stage6/dotroid-quasar-onboarding` | `7df80d87773f877d76b26066a20419230d5c91be` | clean |
| Quasar Stage 6 | `C:\dev\_wt_stage6_quasar` | `stage6/dotroid-quasar-onboarding` | `a4607776420185a33e08de5fe5a6e36d2507f18e` | dirty (P1F/portal/S2S) |
| Dotroid Stage 5 PDS | `C:\dev\_wt_stage5_pds_ee` | `stage5/pds-ee-provisioning` | `7df80d8…` | docs only |
| EMV/EE Stage 5 | `C:\dev\_wt_stage5_emv_engine` | `stage5/pds-ee-provisioning` | `95f6b404…` | dirty (`ee-*` modules) |
| Gate F Dotroid | `C:\dev\_wt_gate_f_dotroid` | `feat/gate-f-telemetry-reliability` | `7df80d8…` | dirty |
| Gate G Dotroid | `C:\dev\_wt_gate_g_dotroid` | `feat/gate-g-security-remediation` | `7df80d8…` | dirty |
| Stage 3 Dotroid | `C:\dev\_wt_stage3_gate_f_dotroid` | `stage3/gate-f-android-integration` | `7df80d8…` | dirty |
| Gate E Dotroid WT | `C:\dev\_wt_gate_e_dotroid` | — | — | **MISSING** (Gate E evidence lives under `Dotroid-phase-1d`) |

## Disposable infrastructure observed

| Container | Bind | Notes |
|---|---|---|
| `stage6_p1f_pg` | `127.0.0.1:55692` | Stage 6 P1F disposable Postgres |
| `stage6_p1f_redis` | `127.0.0.1:56380` | Stage 6 P1F disposable Redis |
| `quasar-postgres` | `127.0.0.1:5435` | Agent 1 / shared — **do not use for Stage 6 HIL** |
| `quasar-redis` / `quasar-migrate` | shared | **do not use** |

## Prior evidence preserved (not modified)

- Stage 5: `STAGE5_PDS_EE_PROVISIONING/` (`STAGE5_PASS_AGENT3`)
- Gate E: `Dotroid-phase-1d/docs/architecture/GATE_E2_5B*` (R1/R2/R3)
- Stage 6 P1C–P1F reports under `STAGE6_DOTROID_QUASAR_ONBOARDING/`
- Gate F/G + Stage 3 telemetry evidence in respective worktrees

## Agent coordination dependencies (Wave 0)

| Agent | Dependency for Phase 3 / HIL |
|---|---|
| Agent 1 | Disposable Quasar Nest endpoints, LAB HTTPS, enrollment/manifest issue APIs, durable receipts |
| Agent 2 | Manager Portal status surfaces for onboarding → device/receipt visibility |
| Agent 3 (this) | PDS install-path enforcement, EE LAB adapters, MP45P HIL operator |

**STOP condition:** Do not proceed to physical install until HIL prerequisites in `STAGE6_MP45P_HIL/MP45P_PREFLIGHT.md` are approved.

---

<a id="section-3"></a>

## Source: `PHASE2_TRACK_5_PDS_EE.md`

# Phase 2 Track 5 — PDS / EE (Wave 0 intake)

## Stage 5 verdict (preserved)

**`STAGE5_PASS_AGENT3`** (review-ready; not merged) — from `_wt_stage5_pds_ee` / `_wt_stage5_emv_engine`.

### What Stage 5 proved (LAB / unit)

- Common EE core + SPI + mock adapter + Topwise adapter module scaffolding (`ee-adapter-topwise`)
- `ee-provisioning` verifiers: manifest signature, artifact SHA-256, package/signer identity, forbidden material
- Quasar provisioning contracts documented (`08_QUASAR_INTEGRATION_CONTRACTS.md`)
- No physical Topwise qualification; no EMV / payments

### Explicit Stage 5 open item (blocks Phase 3 install-path claim)

Stage 5 programme review states:

> Optional: wire `ee-provisioning` verifiers into PDS Path A under a new auth.

Wave 0 code inspection confirms this remains **open**.

## Actual PDS call-chain inspection (Wave 0)

### Manifest verifier capability (exists)

`PdsManifestVerifier.verifyManifestJws()` in Dotroid Stage 5/6 trees performs:

1. Compact JWS parse  
2. ES256 alg / typ / kid checks  
3. Prohibited key-material scan  
4. Canonical claim validation (device / tenant / vendor / adapters)  
5. Key registry lookup (purpose=MANIFEST, non-revoked)  
6. ES256 signature verify  
7. Expiry / not-before / binding options via `VerificationOptions`

### Enrollment-side application (exists, narrow)

`PdsEnrollmentCoordinator.applyVerifiedManifest()` calls `verifyManifestJws` then records applied manifest metadata.

**Callers of `applyVerifiedManifest(`:** **none found** outside its definition (Wave 0 ripgrep across Stage 5/6 Dotroid trees).

### Install / activation path (partial — NOT full chain)

`PackageInstallManager.installPackage()` → `InstallVerificationEngine.validateApk()` → `SilentInstallEngine.installSilently()`.

`InstallVerificationEngine` checks:

- Optional file SHA-256 if `expectedHash` provided  
- Package name from archive  
- Soft downgrade warning  

It does **not** invoke:

- `PdsManifestVerifier`  
- ES256 manifest verification  
- Organization / device binding from signed claims  
- Signer certificate allowlist against manifest  
- EE adapter authorization from manifest  

Therefore: **a unit test of `PdsManifestVerifier` is not sufficient**, and **install-path enforcement is NOT proven**.

## EE on device (observed inventory only)

On attached MP45P (read-only):

| Package | versionName | signer token |
|---|---|---|
| `com.dotroid.ee` | `0.5.0-e32` | `92a8476b` |
| `com.dotroid.ee.adapter.topwise` | `0.4.0-phase3c3` | `e69d509` |

LAB EE packages are present from prior campaigns; Stage 6 Wave 0 did not re-validate adapter selection / activation.

## Gate matrix reconciliation note

Original plan gates **S6-A…S6-L** (integration matrix) and later evidence gates **S6-A…S6-O** (executive / SoR track) both apply. Wave 0 will track both letter systems in Phase 3 evidence; do not omit S6-M/N/O.

---

<a id="section-4"></a>

## Source: `PHASE3_INTEGRATION_SEQUENCE.md`

# Phase 3 Integration Sequence

**Status:** PLANNED — not executed (Wave 0 stop)

## Target sequence (authoritative)

1. Tenant registration  
2. Owner activation  
3. Login  
4. Organization linkage  
5. POS registration  
6. Device identity issuance (≠ hardware serial)  
7. Manifest issuance (ES256)  
8. Manifest verification (full claim set)  
9. Artifact integrity (SHA-256)  
10. Approved activation  
11. Deployment receipt  
12. Portal status  

## Gate coverage

Reconcile plan letters **S6-A…S6-L** with extended evidence letters **S6-A…S6-O**. Phase 3 must produce evidence for every applicable gate; label PARTIAL / NOT_RUN honestly.

## Blockers before execution

- Install-path `PdsManifestVerifier` wiring  
- Agent 1 disposable Quasar/BFF + LAB APK  
- Agent 2 Portal status path  
- HIL prerequisite approval

---

<a id="section-5"></a>

## Source: `PHASE3_API_EVIDENCE.md`

# Phase 3 API Evidence

**Status:** NOT_RUN

Awaiting disposable Quasar + BFF API confirmation from Agent 1 and Portal surfaces from Agent 2. Wave 0 recorded container presence only (`stage6_p1f_pg` / `stage6_p1f_redis`).

---

<a id="section-6"></a>

## Source: `PHASE3_WORKFLOW_RESULTS.md`

# Phase 3 Workflow Results

**Status:** NOT_RUN — Wave 0 only.

No tenant → provisioning → Portal end-to-end demonstration executed in this wave.

---

<a id="section-7"></a>

## Source: `PHASE3_NEGATIVE_TESTS.md`

# Phase 3 Negative Tests

**Status:** NOT_RUN

Required fail-closed cases (integration + HIL):

| Case | Expected | Result |
|---|---|---|
| Wrong artifact hash | Reject activation | NOT_RUN |
| Wrong organization | Reject | NOT_RUN |
| Wrong device binding | Reject | NOT_RUN |
| Invalid signature | Reject | NOT_RUN |
| Expired manifest | Reject | NOT_RUN |
| Unauthorized package | Reject | NOT_RUN |

---

<a id="section-8"></a>

## Source: `MP45P_PREFLIGHT.md`

# MP45P Preflight (Wave 0 — read-only)

**Authorization:** Programme owner authorized controlled LAB HIL for Stage 6.  
**This Wave 0 action:** discovery only. **No install, enrollment, reboot, wipe, or Device Owner change.**

## Device discovery (verified)

| Field | Expected (prior docs) | **Actual** | Match |
|---|---|---|---|
| ADB serial | HE8558H000567 | **HE8558H000567** | YES |
| Model | MP45P / Topwise | **MP45P** (`ro.product.model` / `device`) | YES |
| API level | 27 | **27** | YES |
| Android release | 8.1.x | **8.1.0** | YES |
| Build display | (varies) | `Z3326AE_ETRANZACT_MP45P_TSEC_V2.0.5_user` | recorded |
| Fingerprint | — | `alps/full_tb8765ap1_bsp_1g/...:user/test-keys` | recorded |
| USB powered | — | true | — |
| Battery | — | **100%**, status charging (USB) | — |
| Network | — | WIFI CONNECTED (`wlan0`, validated) | — |

**Serial/model match confirmed — Wave 0 does not STOP for identity mismatch.**

## Package inventory (relevant)

| Package | Present | versionName | versionCode | signatures (short) | lastUpdateTime |
|---|---|---|---|---|---|
| `com.iips.dotroid` | YES | 1.0.1 | 2 | `f7622172` | 2026-12-10 02:31:09 |
| `com.dotroid.ee` | YES | 0.5.0-e32 | 1 | `92a8476b` | 2026-12-07 18:04:13 |
| `com.dotroid.ee.adapter.topwise` | YES | 0.4.0-phase3c3 | 1 | `e69d509` | 2026-12-07 18:07:21 |
| Lab probes (`keystoreprobe`, `tlsprobe`) | YES | — | — | — | prior Gate E |

`com.iips.dotroid` declares DeviceAdminReceiver; `dpm list-owners` unsupported on this API build. `dumpsys device_policy` returned no Device Owner lines in Wave 0 sample.

App private data: **not readable** without root/`run-as` (`NO_APP_DATA_ACCESS`) — enrollment state files not inspectable yet.

## HIL prerequisites checklist

| # | Prerequisite | Wave 0 status |
|---|---|---|
| 1 | Disposable Quasar/BFF endpoints operational | **PARTIAL** — `stage6_p1f_pg/redis` up; live Nest/BFF readiness must be confirmed with Agent 1/2 before H2 |
| 2 | LAB signing custody confirmed | **NOT_VERIFIED this wave** — coordinate with Agent 1 Gate E / signing docs |
| 3 | LAB-signed PDS APK available | **NOT_VERIFIED** — path/hash TBD before H2 |
| 4 | APK SHA-256 captured | **NOT_RUN** (no pull/install) |
| 5 | Expected package + signer documented | **PARTIAL** — current device signer short=`f7622172`; LAB expected signer must be matched before overwrite install |
| 6 | Actual install-path verifier integrated | **FAIL / OPEN** — `PdsManifestVerifier` not wired into `PackageInstallManager` path; Stage 5 noted as optional follow-on |
| 7 | Device enrollment contract ready | **PARTIAL** — Quasar PDS enrollment stack exists; disposable endpoint + token custody TBD |
| 8 | Recovery procedure documented | **PARTIAL** — Gate E R3 recovery docs exist under `Dotroid-phase-1d/.../GATE_E2_5B_R3/recovery/`; Stage 6 HIL-specific recovery must be restated before H2 |
| 9 | Device identity confirmed | **PASS** (serial/model/API) |
| 10 | No production secrets in environment | **ASSUMED LAB** — must re-confirm env files before enrollment |

## Gate for physical operations

**INSTALL / ENROLL / ACTIVATE: BLOCKED until prerequisites 1–8 and 10 are closed and separately approved.**

Allowed now: continued read-only inspection, evidence documentation, Agent 1/2 API coordination, install-path remediation design (no device write).

---

<a id="section-9"></a>

## Source: `MP45P_DEVICE_IDENTITY.md`

# MP45P Device Identity (Wave 0)

| Attribute | Value |
|---|---|
| Trusted serial | `HE8558H000567` |
| Model | `MP45P` |
| Product / device | `MP45P` |
| API | `27` |
| Release | `8.1.0` |
| Build | `Z3326AE_ETRANZACT_MP45P_TSEC_V2.0.5_user` |
| Build fingerprint | `alps/full_tb8765ap1_bsp_1g/tb8765ap1_bsp_1g:8.1.0/O11019/1754908143:user/test-keys` |
| ADB state | `device` |
| Transport | USB (`transport_id` observed) |
| PDS package | `com.iips.dotroid` @ `1.0.1` (`versionCode=2`) |
| PDS codePath | `/data/app/com.iips.dotroid-C9hRKXao8hli_0BNsyxGlA==/base.apk` |
| PDS signature token | `PackageSignatures{… [f7622172]}` |
| Device Admin component | `com.iips.dotroid/com.iips.launcher.policy.DeviceAdminReceiver` (declared) |

Identity matches prior Gate E / programme documentation. No identity stop.

---

<a id="section-10"></a>

## Source: `MP45P_ARTIFACT_INVENTORY.md`

# MP45P Artifact Inventory

**Status:** NOT_RUN (Wave 0 — no LAB APK pull/install)

## Pending before H2

| Item | Status |
|---|---|
| LAB-signed PDS APK path | TBD (Agent 1 / signing custody) |
| APK SHA-256 | NOT_CAPTURED |
| Expected package | `com.iips.dotroid` (target) |
| Expected signer (LAB) | NOT_DOCUMENTED this wave |
| On-device current signer token | `f7622172` (observed) |
| EE LAB APKs | Present on device from prior campaigns; not re-hashed this wave |

Do not install until LAB artifact SHA-256 and signer are recorded here.

---

<a id="section-11"></a>

## Source: `MP45P_INSTALL_EVIDENCE.md`

# MP45P Install Evidence

**Status:** NOT_RUN — H2 blocked pending HIL prerequisites (see `MP45P_PREFLIGHT.md`).

Wave 0 performed no package install, sideload, or overwrite.

---

<a id="section-12"></a>

## Source: `MP45P_ENROLLMENT_EVIDENCE.md`

# MP45P Enrollment Evidence

**Status:** NOT_RUN — H3 blocked. App private enrollment state not readable without elevated access (`NO_APP_DATA_ACCESS` in Wave 0).

---

<a id="section-13"></a>

## Source: `MP45P_MANIFEST_EVIDENCE.md`

# MP45P Manifest Evidence

**Status:** NOT_RUN — H4/H5/H6 blocked pending disposable endpoint + install-path verifier integration.

---

<a id="section-14"></a>

## Source: `MP45P_RECEIPT_EVIDENCE.md`

# MP45P Receipt Evidence

**Status:** NOT_RUN — H7 blocked.

---

<a id="section-15"></a>

## Source: `MP45P_NEGATIVE_TESTS.md`

# MP45P Negative Tests

**Status:** NOT_RUN — H8 blocked.

Planned rejections (must all FAIL CLOSED when executed):

- Wrong artifact hash  
- Wrong organization binding  
- Wrong device binding  
- Invalid ES256 signature  
- Expired manifest  
- Unauthorized package identity

---

<a id="section-16"></a>

## Source: `MP45P_SECURITY_INSPECTION.md`

# MP45P Security Inspection

**Status:** PARTIAL (Wave 0 read-only) / H9 full scan NOT_RUN

## Wave 0 observations

- No production enrollment attempted.
- No TMK/TPK/PIN/card material handling performed.
- On-device package dump and build props contain no payment key material in Wave 0 samples.
- Full inspection of manifests, downloaded artifacts, and runtime logs deferred until H4–H6 execute.

## Required before PASS

Confirm absence of TMK, TPK, PIN, payment keys, and production secrets in:

- Issued manifests  
- Downloaded artifacts  
- Device / Quasar logs for the HIL session

---

<a id="section-17"></a>

## Source: `MP45P_FINAL_VERDICT.md`

# MP45P Final Verdict

**Verdict:** `WAVE_0_PREFLIGHT_PASS_INSTALL_BLOCKED`

| Gate | Result |
|---|---|
| H1 Identity | **PASS** — serial `HE8558H000567`, model MP45P, API 27 |
| H2 LAB install | **NOT_RUN** — blocked |
| H3 Enrollment | **NOT_RUN** — blocked |
| H4 Manifest | **NOT_RUN** — blocked |
| H5 Artifact integrity | **NOT_RUN** — blocked |
| H6 Activation | **NOT_RUN** — blocked (install-path verifier gap) |
| H7 Receipt | **NOT_RUN** — blocked |
| H8 Negative tests | **NOT_RUN** — blocked |
| H9 Key-material inspection | **PARTIAL** — no LAB session yet |

Do **not** claim HIL complete. Do **not** convert NOT_RUN → PASS.

---

<a id="section-18"></a>

## Source: `STAGE6_FINAL_EXECUTIVE_REPORT.md`

# Stage 6 Final Executive Report (Agent 3 interim — Wave 0)

## Scope executed

Wave 0 only: worktree inventory, Stage 5 / Gate E evidence review, PDS install-path call-chain inspection, read-only MP45P discovery, HIL prerequisite gate.

## Critical finding

**PDS verification is not enforced at the actual install/activation decision point.**  
`PackageInstallManager` → `InstallVerificationEngine` performs optional hash + package name checks only. `PdsManifestVerifier` / `applyVerifiedManifest` are unused by that path.

## MP45P

Physical device identity **PASS** (HE8558H000567 / MP45P / API 27). Install and all H2–H8 steps **blocked** pending prerequisites.

## Phase 2 / 3 / 4

| Area | Status |
|---|---|
| Stage 5 PDS/EE evidence | Preserved (`STAGE5_PASS_AGENT3`) |
| Phase 2 Track 5 close | **OPEN** — install-path gap |
| Phase 3 full integration | **NOT_RUN** |
| MP45P HIL | **Wave 0 only** |
| Phase 4 consolidation | **Interim** — Agents 1/2 results not yet collected |

## Restrictions observed

No commits, pushes, production use, payments, Device Owner provisioning, wipe, or firmware changes.

## Required programme verdict

**Not claimed.** Target `STAGE6_PHASE3_AND_HIL_COMPLETE_WITH_EVIDENCE` remains unmet after Wave 0.

---

<a id="section-19"></a>

## Source: `STAGE6_FINAL_VERDICT.md`

# Stage 6 Final Verdict (Agent 3 — Wave 0 interim)

**Claimed verdict:** none of the acceptance-complete verdicts.

**Honest interim verdict:** `WAVE_0_COMPLETE_HIL_AND_PHASE3_BLOCKED`

| Acceptance criterion | Result |
|---|---|
| 1. PDS verify on actual install path | **FAIL / OPEN** |
| 2. EE LAB integration demonstrated | **NOT_RUN** this wave (prior Stage 5 unit/LAB only) |
| 3. Full Phase 3 workflow | **NOT_RUN** |
| 4. Physical MP45P HIL where prereqs permit | **H1 PASS**; H2–H8 **NOT_RUN** |
| 5. Invalid artifacts rejected | **NOT_RUN** |
| 6. Receipts visible/durable | **NOT_RUN** |
| 7. Security checks | **PARTIAL** (Wave 0 constraints) |
| 8. Phase 4 consolidation | **INTERIM** |
| 9. Untested/blocked documented | **YES** (this tree) |

**Do not claim production readiness.**  
**Do not convert NOT_RUN into PASS.**

Target when unblocked: `STAGE6_PHASE3_AND_HIL_COMPLETE_WITH_EVIDENCE`


---

## Source: `INSTALL_PATH_VERIFIER_INTEGRATION.md` (appended 2026-12-10)

# Stage 6 � PDS Install-Path Verifier Integration

**Date:** 2026-12-10  
**Scope authorized:** Wire `PdsManifestVerifier` / `applyVerifiedManifest` into the actual install path only.  
**Physical HIL:** **NOT authorized / NOT performed.**

## Verdict (this slice)

**`STAGE6_INSTALL_PATH_VERIFIER_INTEGRATED_WITH_EVIDENCE`**

Does **not** claim Phase 3 complete, HIL complete, or production readiness.

## Call chain (after change)

1. `PackageInstallManager.installPackage(apk, package, manifestJws, �)`  
2. Rejects blank `manifestJws` (no hash-only overload usable)  
3. `InstallVerificationEngine.validateManifestBoundApk(�)`  
4. `PdsInstallPathGate.authorizeInstall(�)`  
5. `PdsEnrollmentCoordinator.applyVerifiedManifest(verifier, jws, �)`  
   - ES256 + trusted `mfs-*` key (MANIFEST purpose)  
   - Device / device_identity_ref / tenant (organization) binding  
   - Expiry / rollback / adapter checks  
6. Resolve authorized artifact from verified claims (`approved_pds_version` | `approved_ee_version` | `approved_vendor_adapter`)  
7. Mandatory APK SHA-256 match to claim `apk_sha256`  
8. Optional archive package-name match  
9. Only then `SilentInstallEngine.installSilently`  
10. Same gate used by `StagedInstallEngine.executeStagedInstall`  
11. App Pocket UI fail-closed without manifest JWS  

Legacy `validateApk(�, expectedHash?)` and hash-only `installPackage` are `@Deprecated(ERROR)` / always reject.

## Changed files

| File | Change |
|---|---|
| `app/src/main/java/com/iips/launcher/security/pds/PdsInstallPathGate.kt` | **NEW** mandatory install-path gate |
| `app/src/launcher/java/com/iips/launcher/install/InstallVerificationEngine.kt` | Manifest-bound validation; removes optional-hash bypass |
| `app/src/launcher/java/com/iips/launcher/install/PackageInstallManager.kt` | Requires `manifestJws`; returns attempt result |
| `app/src/launcher/java/com/iips/launcher/deployment/StagedInstallEngine.kt` | Requires `manifestJws` |
| `app/src/launcher/java/com/iips/launcher/deployment/RolloutManager.kt` | Fail-closed blank manifest |
| `app/src/launcher/java/com/iips/launcher/pocket/ui/AppPocketActivity.kt` | Blocks install without signed manifest |
| `app/src/test/java/.../PdsInstallPathGateTest.kt` | **NEW** positive/negative/regression/integration tests |
| `app/src/test/java/.../PdsHttpEnrollmentTransportEnvelopeTest.kt` | Stub missing `ConfigService` methods so unit test set compiles |

## Test command

```text
JAVA_HOME=C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot
.\gradlew.bat :app:testLauncherDebugUnitTest ^
  --tests "com.iips.launcher.security.pds.PdsInstallPathGateTest" ^
  --tests "com.iips.launcher.security.pds.PdsPhase1CEnrollmentAndManifestTest" ^
  --no-daemon
```

## Test results

| Suite | Tests | Failures | Errors |
|---|---|---|---|
| `PdsInstallPathGateTest` | **11** | **0** | **0** |
| `PdsPhase1CEnrollmentAndManifestTest` (regression) | included in same Gradle run | **0** | **0** |

`PdsInstallPathGateTest` cases:

- Positive: approve when manifest binds package + SHA-256; records applied manifest  
- Missing / blank manifest (no bypass)  
- Wrong artifact hash  
- Unauthorized package  
- Wrong tenant (organization)  
- Wrong device  
- Invalid signature  
- Expired manifest  
- Archive package mismatch  
- Regression: hash-only cannot authorize  
- Install-path orchestration: silent install only after gate approval  

XML: `app/build/test-results/testLauncherDebugUnitTest/TEST-com.iips.launcher.security.pds.PdsInstallPathGateTest.xml`

## APK / install-path evidence

- LAB golden SPEC-04 vectors (`pds-phase-1c-enrollment-manifest-vectors.v1.json`) exercised through **applyVerifiedManifest** on the install gate.  
- Artifact binding uses signed claim fields `package_name` + `apk_sha256` (existing ES256 architecture; LAB keyset).  
- No production signing, no device install, no MP45P operations in this slice.

## Still blocked (requires separate approval)

- MP45P H2�H9 physical HIL  
- Full Phase 3 tenant?Portal workflow demo  
- LAB APK custody / disposable Quasar live enrollment for HIL  


---

## Source: `PRE_HIL_READINESS.md` (appended 2026-12-10)

# Stage 6 � Pre-HIL Readiness Evidence (Agent 3)

**Date:** 2026-12-10  
**Authorization:** Pre-HIL readiness + evidence consolidation only  
**Physical MP45P install/enroll/HIL:** **NOT performed** (STOP � needs separate approval)

## Interim verdict

**`STAGE6_PRE_HIL_READINESS_PARTIAL_WITH_BLOCKERS`**

Install-path verifier + LAB APK identity evidence are ready. Live disposable Nest/BFF enrollment?manifest?receipt demo did **not** complete this session.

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

**Rejected as HIL candidate:** `_wt_stage6_dotroid\app-launcher-release.apk` � different signer (`CN=Dotoid�`, cert SHA-256 `7a9ff20e�`), not LAB GateB1.

**On-device (read-only, Wave 0 / this session):** `com.iips.dotroid` 1.0.1 / vc=2, lastUpdateTime `2026-12-10 02:31:09` � correlates with LAB APK mtime `02:30:07`. PackageSignatures short token `f7622172` (PM dump). **No reinstall performed.**

### Manifest claim match

| Check | Result |
|---|---|
| Install-path gate binds verified claims ? `package_name` + `apk_sha256` | **PASS** � `PdsInstallPathGateTest` 11/11 |
| Golden SPEC-04 vectors exercise ES256 + device/tenant/expiry/sig negatives | **PASS** |
| Live Quasar-issued manifest claiming APK SHA-256 `fc586649�` for `com.iips.dotroid` | **NOT_RUN** � disposable Nest did not reach listen |

### Fail-closed legacy paths

| Path | Status |
|---|---|
| `InstallVerificationEngine.validateApk(�, expectedHash?)` | `@Deprecated(ERROR)` / always rejects |
| `PackageInstallManager.installPackage(�, expectedHash?)` | `@Deprecated(ERROR)` / rejects |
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
| Quasar Nest `127.0.0.1:3410` (P1F `.env.p1f.local`) | **BLOCKED this session** � boot reached `AppModule` then hung; never bound `:3410`; process stopped |
| BFF `127.0.0.1:3081` | **NOT_STARTED** � `_wt_stage6_bff` has no loadable `.env` / `.bff-vault-p1f\.env` (vault contains sessions only) |
| Shared `quasar-postgres:5435` / host `:3000` | **Not used** for Stage 6 HIL |

### Contracts (from Agent 1 LAB doc � verified in code / prior P1F evidence)

Base (when Nest up): `http://127.0.0.1:3410/api/v1`

| Operation | Path | Auth |
|---|---|---|
| PDS enroll challenge | `POST /device/pds/enroll/challenge` | enrollment token |
| PDS enroll verify | `POST /device/pds/enroll/verify` | signed challenge |
| Manifest fetch | `GET /device/pds/manifest` | device signature |
| Receipt / status | `POST /device/pds/manifest/status` | device signature ? durable `pds_manifest_status` |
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
| Portal vitest | **NOT_RUN** � `vitest.config.ts` failed to load in this session |

### Security posture checks

| Control | Evidence | Result |
|---|---|---|
| No signature bypass on install path | Unit tests + deprecated legacy APIs | **PASS (code)** |
| Cross-tenant / S2S guard | `dotroid-s2s.guard.spec` 3/3; pos-fleet S2S vs JWT split in controller | **PASS (unit)** |
| Geofence non-enforcing / SHADOW | Controller: GET geofence S2S-or-JWT (SHADOW); PUT/DELETE **TenantJwtGuard only**; prior Agent2 `POS_GEOFENCE_DISABLED` Portal evidence | **PASS (code + prior)** � live Portal UI not re-run |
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

Quasar Stage 6 @ `a460777�` remains dirty with Agent 1/2 work � **not modified by this pre-HIL pass beyond docs/test-results**.

**No commits / pushes / merges / tags.**

---

## Remaining blockers before physical HIL

1. Disposable Nest must fully start and listen on `127.0.0.1:3410`.  
2. BFF env + process for Portal receipt path (or alternate agreed query).  
3. LAB enrollment token + disposable identity seed in `quasar_p1f`.  
4. Quasar-issued ES256 manifest with `package_name=com.iips.dotroid` and `apk_sha256=fc586649�` (+ LAB signer pin).  
5. BFF git provenance remains documented blocker (non-blocking for LAB HIL if operational BFF runs).  
6. Explicit programme approval for MP45P H2+.

---

## Explicit non-claims

- Not `STAGE6_PHASE3_AND_HIL_COMPLETE_WITH_EVIDENCE`  
- Not production ready  
- No MP45P install/enroll/reboot/wipe/DO  
- No payments / EMV / production credentials  


---

## Source: `PRE_HIL_RECOVERY.md` (appended 2026-12-10)


# Stage 6 � Pre-HIL Recovery Campaign Evidence

**Date:** 2026-12-10  
**Prior verdict:** `STAGE6_PRE_HIL_READINESS_PARTIAL_WITH_BLOCKERS`  
**Physical MP45P:** NOT performed

## Updated verdict

**`STAGE6_PRE_HIL_RECOVERY_PARTIAL_PASS_WITH_REMAINING_PORTAL_GAP`**

Nest + BFF restored; LAB enrollment/manifest/receipt demonstrated for exact APK; install-path **signer pin enforcement** added and tested. Portal authenticated receipt UI path still incomplete. BFF git provenance blocker preserved.

---

## Agent 3 � Signer enforcement (closed)

### Finding
`PdsInstallPathGate` previously extracted `signer_cert_sha256` from claims but **did not compare** them to APK archive certificates. `PackageSignatureValidator` hardcodes a non-LAB Dotoid hash and is **not** on the PDS install path.

### Fix
- Mandatory pin presence (`SIGNER_PIN_MISSING`)
- Readable archive certs (`SIGNER_UNREADABLE`)
- Match against pins (`SIGNER_MISMATCH`)
- `InstallVerificationEngine` extracts archive cert SHA-256 and passes into the gate
- GateB1 pin `daf21d20�` accepted by comparator; wrong signer rejected

### Tests
`PdsInstallPathGateTest` **14/14 PASS** (XML preserved). Includes GateB1 mismatch/unreadable/pin comparator cases.

---

## Agent 1 � Nest / BFF / enroll / manifest / receipt

### Nest boot hang diagnosis
| Observation | Detail |
|---|---|
| Symptom | Appeared hung after `AppModule dependencies initialized` |
| Root cause | **CPU-bound Nest route/controller registration** (not a hard deadlock). Process used high CPU for ~7 minutes before `RoutesResolver` / `successfully started` |
| Redis | Cleared for isolate; Redis was **not** the primary blocker |
| Resolution | Allow long boot; Nest reached listen on `127.0.0.1:3410` |
| Health | `GET /health` ? **200** |
| Keys | `GET /api/v1/device/pds/keys` ? **200** |

### BFF
| Item | Result |
|---|---|
| Env | Created local LAB `.env.p1f.local` (synthetic; not for commit/prod) |
| Listen | `http://127.0.0.1:3081` |
| Health | `{"ok":true,...,"dotroid_tenant_sor":true}` |
| Provenance | **BLOCKED / DOCUMENTED** (no `.git` on `_wt_stage6_bff`) � preserved |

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
| 1 | APPLIED | com.iips.dotroid | daf21d20� |

### Suites
- `pds-device-identity-and-manifest.spec` **6/6 PASS**
- `dotroid-s2s.guard.spec` **3/3 PASS** (prior)

---

## Agent 2 � Portal

| Item | Result |
|---|---|
| Vitest failure root cause | `vitest` / deps missing (`Cannot find module 'vitest/config'`) |
| Fix | `npm install` in `iips-admin` |
| Vitest run | **10/10 PASS** (`lib/pos-inventory/validation.test.ts`) � only test file present |
| Authenticated Portal receipt UI | **NOT_RUN / GAP** � BFF `/api/v1/pos/devices` requires session; no dedicated receipt read surface wired this campaign |
| Geofence SHADOW | Preserved (TenantJwt-only mutations; prior evidence) |
| Tenant isolation | S2S unit tests PASS; greenfield 409 behavior preserved in prior P1F |

---

## Remaining blockers before physical HIL

1. Portal/BFF authenticated receipt visibility end-to-end (session login ? status surface).  
2. Nest HTTP path re-issue of LAB-overridden manifest after restart with `STAGE6_LAB_*` env loaded in the long-lived Nest process (demo used in-process LAB services + durable DB).  
3. BFF git provenance still documented blocker.  
4. Explicit MP45P H2+ authorization.

---

## Explicit non-claims

- Not full Phase 3 E2E Portal UX  
- Not physical HIL  
- Not production ready  


---

## Source: `PRE_HIL_INTEGRATION.md` (appended 2026-12-10)


# Stage 6 � Final Pre-HIL Integration Campaign Evidence

**Date:** 2026-12-10  
**Prior verdict:** `STAGE6_PRE_HIL_RECOVERY_PARTIAL_PASS_WITH_REMAINING_PORTAL_GAP`  
**Physical MP45P:** NOT performed

## Updated verdict

**`STAGE6_PRE_HIL_INTEGRATION_PASS_AWAITING_HIL_AUTH`**

HTTP enrollment/manifest/receipt against long-lived Nest with LAB override; authenticated BFF receipt visibility with negatives; Portal Vitest including receipt auth boundaries; signer enforcement preserved. BFF git provenance remains documented blocker. Physical HIL not authorized.

---

## Agent 1 � Nest / BFF / HTTP enroll / manifest / receipt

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

## Agent 2 � Portal / BFF receipt path

| Check | Result |
|---|---|
| BFF `GET /api/v1/pos/devices/:id/manifest-receipt` | Implemented (session ? S2S ? Nest) |
| Nest `GET /tenant-portal/pos-fleet/devices/:id/manifest-receipt` | Implemented (tenant-scoped) |
| Portal client + panel | `pos-fleet-receipt.ts` + `DotroidManifestReceiptPanel` in device detail |
| Authenticated receipt | **200** via Dotroid SoR cookie session |
| Unauthenticated | **401** |
| Cross-tenant | **403** |
| Portal Vitest | **17/17 PASS** |
| BFF node:test POS suite | **6/6 PASS** (includes receipt 401) |

Raw: `test-results/prehil-bff-receipt-demo.json`

---

## Agent 3 � PDS/EE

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

