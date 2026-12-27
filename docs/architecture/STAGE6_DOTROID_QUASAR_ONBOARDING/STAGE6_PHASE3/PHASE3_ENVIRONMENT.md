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
