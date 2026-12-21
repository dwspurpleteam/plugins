CREATE TABLE activation (
    id uuid PRIMARY KEY,
    plugin_id varchar(256) NOT NULL CHECK (plugin_id = 'quiz'),
    call_id varchar(256) NOT NULL,
    room_id varchar(256),
    plugin_version varchar(256),
    registry_id varchar(256),
    immutable_control_hash bytea,
    secret_fingerprint bytea NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('STARTING','ACTIVE','STOPPED')),
    sdk_status varchar(16) NOT NULL CHECK (sdk_status IN ('CONNECTING','CONNECTED','DEGRADED','STOPPED')),
    generation bigint NOT NULL DEFAULT 0 CHECK (generation >= 0),
    activation_secret_ciphertext bytea,
    secret_nonce bytea,
    secret_key_id varchar(64),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    stopped_at timestamptz,
    roster_observed_at timestamptz,
    roster_version bigint NOT NULL DEFAULT 0 CHECK (roster_version >= 0),
    call_end_confirmed_at timestamptz,
    UNIQUE(id,call_id),
    CHECK ((status = 'STOPPED') = (stopped_at IS NOT NULL)),
    CHECK (status = 'STOPPED' OR (plugin_version IS NOT NULL AND registry_id IS NOT NULL
        AND immutable_control_hash IS NOT NULL AND activation_secret_ciphertext IS NOT NULL
        AND octet_length(secret_nonce) = 12 AND secret_key_id IS NOT NULL))
);
CREATE TABLE activation_member (
    activation_id uuid NOT NULL REFERENCES activation(id) ON DELETE CASCADE,
    subject_id varchar(256) NOT NULL,
    participant_identity varchar(256) NOT NULL,
    member_role varchar(16) NOT NULL CHECK (member_role IN ('speaker','moderator')),
    present boolean NOT NULL,
    observed_at timestamptz NOT NULL,
    PRIMARY KEY (activation_id, subject_id)
);
