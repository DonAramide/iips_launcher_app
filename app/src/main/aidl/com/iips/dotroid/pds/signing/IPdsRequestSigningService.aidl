// Request-signing service hosted by the PDS app (com.iips.dotroid), which owns the enrolled
// device key `pds_device_key_v1` in its Android Keystore. Only com.dotroid.ee, verified by
// calling UID and signing certificate, may call it. Keep identical in both repositories.
package com.iips.dotroid.pds.signing;

import android.os.Bundle;

interface IPdsRequestSigningService {
    int protocolVersion();

    /** device_id, tenant_id, key_id, key_version, lifecycle_state, public_key_spki_b64, status. */
    Bundle identityStatus();

    /**
     * route, method, path, canonical_query, body_sha256_hex, timestamp_sec, nonce in;
     * status, device_id, key_id, key_version, sig_b64url, public_key_spki_b64 out.
     */
    Bundle signCardRequest(in Bundle request);

    /**
     * Versioned enrollment binding. nonce in; status and binding fields plus PDS signature out.
     * Protocol version stays 1 so existing identity and signing clients remain compatible.
     */
    Bundle enrollmentBinding(in Bundle request);

    /** Authoritative TID/MID assignment for the enrolled device. Same proof model as enrollmentBinding. */
    Bundle terminalAssignment(in Bundle request);

    /** Read-only terminal payment configuration. Same proof model as terminalAssignment. */
    Bundle terminalPaymentConfiguration(in Bundle request);

    /**
     * Restricted non-financial configuration for software-tier LAB acceptance.
     * Does not issue financial terminal bindings, processor credentials or keys.
     */
    Bundle restrictedTerminalConfiguration(in Bundle request);

    /**
     * Authenticated post-enrollment lifecycle refresh. REGISTERED devices may call this.
     * Does not promote trust tier or grant financial capabilities.
     */
    Bundle lifecycleRefresh(in Bundle request);

    /**
     * Isolated engineering TEST transaction. REGISTERED devices may call this.
     * Never carries PAN, track, PIN or processor credentials. Outcome is TEST_REQUEST_ACCEPTED.
     */
    Bundle engineeringTestTransaction(in Bundle request);

    /** Status retrieval for an isolated engineering TEST request. */
    Bundle engineeringTestTransactionStatus(in Bundle request);
}
