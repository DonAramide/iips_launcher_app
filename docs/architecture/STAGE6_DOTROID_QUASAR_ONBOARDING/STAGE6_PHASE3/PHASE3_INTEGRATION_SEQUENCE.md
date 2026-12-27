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
