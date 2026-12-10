# MP45P Artifact Inventory (Pre-HIL)

**Physical install:** NOT_RUN (not authorized)

## Intended LAB APK for future H2 (when approved)

| Field | Value |
|---|---|
| Path | `C:\dev\Dotroid-phase-1d\app\build\outputs\apk\launcher\release\app-launcher-release.apk` |
| Variant | launcherRelease |
| Package | `com.iips.dotroid` |
| versionName / versionCode | `1.0.1` / `2` |
| APK SHA-256 | `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2` |
| Signer | `CN=Dotroid PDS LAB Release GateB1, OU=LAB-ONLY, …` |
| Signer cert SHA-256 | `daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097` |

## Not for HIL

| APK | Reason |
|---|---|
| `_wt_stage6_dotroid\app-launcher-release.apk` | Non-LAB signer (`CN=Dotoid…` / `7a9ff20e…`) |

## Manifest binding gap (pre-HIL)

Quasar must issue a SPEC-04 manifest whose `approved_*` block lists:

- `package_name` = `com.iips.dotroid`
- `apk_sha256` = `fc586649b790e355aa81e5c4338ea7b4852a8b903571cdeee2dd12d0201fe8f2`
- signer pin aligned to LAB cert SHA-256 above

Live issuance: **NOT_RUN** this session (Nest not listening).
