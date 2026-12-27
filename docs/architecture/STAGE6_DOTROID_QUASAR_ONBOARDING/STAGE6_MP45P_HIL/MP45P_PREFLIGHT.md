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
