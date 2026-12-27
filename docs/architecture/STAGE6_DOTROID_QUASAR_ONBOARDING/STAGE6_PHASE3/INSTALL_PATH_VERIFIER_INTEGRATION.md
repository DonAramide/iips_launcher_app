# Stage 6 — PDS Install-Path Verifier Integration

**Date:** 2026-12-10  
**Scope authorized:** Wire `PdsManifestVerifier` / `applyVerifiedManifest` into the actual install path only.  
**Physical HIL:** **NOT authorized / NOT performed.**

## Verdict (this slice)

**`STAGE6_INSTALL_PATH_VERIFIER_INTEGRATED_WITH_EVIDENCE`**

Does **not** claim Phase 3 complete, HIL complete, or production readiness.

## Call chain (after change)

1. `PackageInstallManager.installPackage(apk, package, manifestJws, …)`  
2. Rejects blank `manifestJws` (no hash-only overload usable)  
3. `InstallVerificationEngine.validateManifestBoundApk(…)`  
4. `PdsInstallPathGate.authorizeInstall(…)`  
5. `PdsEnrollmentCoordinator.applyVerifiedManifest(verifier, jws, …)`  
   - ES256 + trusted `mfs-*` key (MANIFEST purpose)  
   - Device / device_identity_ref / tenant (organization) binding  
   - Expiry / rollback / adapter checks  
6. Resolve authorized artifact from verified claims (`approved_pds_version` | `approved_ee_version` | `approved_vendor_adapter`)  
7. Mandatory APK SHA-256 match to claim `apk_sha256`  
8. Optional archive package-name match  
9. Only then `SilentInstallEngine.installSilently`  
10. Same gate used by `StagedInstallEngine.executeStagedInstall`  
11. App Pocket UI fail-closed without manifest JWS  

Legacy `validateApk(…, expectedHash?)` and hash-only `installPackage` are `@Deprecated(ERROR)` / always reject.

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

- MP45P H2–H9 physical HIL  
- Full Phase 3 tenant→Portal workflow demo  
- LAB APK custody / disposable Quasar live enrollment for HIL  
