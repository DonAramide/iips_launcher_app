# MP45P Physical HIL — Evidence Checklist & Recovery (NOT EXECUTED)

**Status:** Prepared only. Physical operations require separate explicit authorization.  
**Device (Wave 0):** Topwise MP45P `HE8558H000567` · API 27  
**LAB APK:** `com.iips.dotroid` 1.0.1 / versionCode 2  
**APK SHA-256:** `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2`  
**GateB1 signer SHA-256:** `daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097`

## Preconditions (must be green before H2+)

- [ ] Disposable Nest `:3410` healthy with `STAGE6_LAB_*` override loaded
- [ ] Disposable BFF `:3081` healthy; session login works
- [ ] HTTP enroll + ES256 manifest issued for this APK hash/package/signer
- [ ] Durable receipt visible via authenticated BFF receipt path
- [ ] Install-path GateB1 signer enforcement tests 14/14
- [ ] Explicit written authorization for physical HIL (this campaign does **not** grant it)

## HIL evidence steps (future authorization only)

1. Confirm device USB/debug connectivity (read-only `adb devices`, no wipe).
2. Capture pre-install package state for `com.iips.dotroid`.
3. Sideload **only** the LAB APK with matching hash; record `adb install` exit + logcat.
4. Capture post-install `dumpsys package` signer cert SHA-256; must equal GateB1 pin.
5. Enroll via disposable Quasar/BFF (no production credentials).
6. Fetch/apply provisioning manifest; verify device reports receipt `installed`/`APPLIED`.
7. Portal: authenticated receipt shows manifest id, device id, artifact version, status.
8. Negative: wrong-signer APK rejected by install-path gate (lab harness or unit replay).
9. Confirm geofence remains SHADOW (no enforcement mutation).
10. No payments / EMV / production traffic.

## Recovery procedure (if HIL aborts)

1. Stop further device commands immediately.
2. Capture logcat + Nest/BFF logs + last receipt row to `STAGE6_PHASE3/test-results/`.
3. Do **not** factory-reset / wipe / change Device Owner without separate approval.
4. If device left mid-enroll: document lifecycle state; prefer REVOKED via LAB admin only if authorized.
5. Restore disposable Nest/BFF from LAB env; re-run HTTP demo to prove stack health.
6. Update acceptance matrix with failure evidence; request new approval before retry.

## Explicit non-operations (this document does not authorize)

MP45P install, enroll, activate, reboot, wipe, Device Owner changes, production credentials, production deployment, payments, EMV.
