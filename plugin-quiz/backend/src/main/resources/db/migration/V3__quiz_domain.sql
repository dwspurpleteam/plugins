CREATE TABLE quiz_template (
    id uuid PRIMARY KEY,
    room_id varchar(256) NOT NULL,
    state varchar(16) NOT NULL CHECK (state IN ('DRAFT','READY')),
    title varchar(200) NOT NULL DEFAULT '',
    definition_json jsonb NOT NULL CHECK (jsonb_typeof(definition_json) = 'object'),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    created_by varchar(256) NOT NULL,
    updated_by varchar(256) NOT NULL
);
CREATE INDEX quiz_template_room_page ON quiz_template(room_id,updated_at DESC,id);
CREATE TABLE quiz (
    id uuid PRIMARY KEY,
    activation_id uuid NOT NULL REFERENCES activation(id) ON DELETE CASCADE,
    source_template_id uuid REFERENCES quiz_template(id) ON DELETE SET NULL,
    source_template_version bigint,
    title varchar(200) NOT NULL DEFAULT '',
    state varchar(16) NOT NULL CHECK (state IN ('DRAFT','READY','RUNNING','COMPLETED','CANCELLED')),
    current_question_id uuid,
    timer_mode varchar(16) DEFAULT 'MANUAL' CHECK (timer_mode IN ('MANUAL','GLOBAL','QUESTION')),
    seconds integer CHECK (seconds BETWEEN 1 AND 86400),
    allow_change boolean DEFAULT true,
    reveal varchar(24) DEFAULT 'AFTER_QUIZ' CHECK (reveal IN ('AFTER_QUESTION','AFTER_QUIZ','NEVER')),
    quiz_deadline timestamptz,
    control_version bigint NOT NULL DEFAULT 0 CHECK (control_version >= 0),
    state_version bigint NOT NULL DEFAULT 0 CHECK (state_version >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    completed_at timestamptz,
    end_reason varchar(64),
    CHECK (timer_mode <> 'MANUAL' OR seconds IS NULL),
    CHECK ((state IN ('COMPLETED','CANCELLED')) = (completed_at IS NOT NULL))
);
CREATE UNIQUE INDEX one_nonterminal_quiz ON quiz(activation_id) WHERE state IN ('DRAFT','READY','RUNNING');
CREATE INDEX quiz_activation_page ON quiz(activation_id,created_at DESC);
CREATE INDEX quiz_deadline_due ON quiz(quiz_deadline) WHERE state='RUNNING' AND quiz_deadline IS NOT NULL;
CREATE TABLE question (
    id uuid PRIMARY KEY,
    quiz_id uuid NOT NULL REFERENCES quiz(id) ON DELETE CASCADE,
    ordinal integer NOT NULL CHECK (ordinal BETWEEN 0 AND 999),
    text varchar(4000) NOT NULL DEFAULT '',
    choice_type varchar(16) CHECK (choice_type IN ('SINGLE','MULTIPLE')),
    state varchar(16) NOT NULL DEFAULT 'NOT_OPENED' CHECK (state IN ('NOT_OPENED','OPEN','CLOSED')),
    opened_at timestamptz,
    closed_at timestamptz,
    deadline timestamptz,
    close_reason varchar(64),
    UNIQUE(quiz_id,ordinal), UNIQUE(quiz_id,id),
    CHECK (state <> 'OPEN' OR (opened_at IS NOT NULL AND closed_at IS NULL)),
    CHECK (state <> 'CLOSED' OR (opened_at IS NOT NULL AND closed_at IS NOT NULL))
);
CREATE UNIQUE INDEX one_open_question ON question(quiz_id) WHERE state='OPEN';
CREATE INDEX question_deadline_due ON question(deadline) WHERE state='OPEN' AND deadline IS NOT NULL;
ALTER TABLE quiz ADD CONSTRAINT current_question_same_quiz FOREIGN KEY(id,current_question_id) REFERENCES question(quiz_id,id);
CREATE TABLE question_option (
    id uuid PRIMARY KEY,
    question_id uuid NOT NULL REFERENCES question(id) ON DELETE CASCADE,
    ordinal integer NOT NULL CHECK (ordinal BETWEEN 0 AND 99),
    text varchar(1000) NOT NULL DEFAULT '',
    is_correct boolean NOT NULL DEFAULT false,
    UNIQUE(question_id,ordinal), UNIQUE(question_id,id)
);
CREATE TABLE question_participant (
    question_id uuid NOT NULL REFERENCES question(id) ON DELETE CASCADE,
    subject_id varchar(256) NOT NULL,
    admitted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(question_id,subject_id)
);
CREATE TABLE answer (
    question_id uuid NOT NULL,
    subject_id varchar(256) NOT NULL,
    revision bigint NOT NULL CHECK (revision >= 1),
    accepted_at timestamptz NOT NULL,
    PRIMARY KEY(question_id,subject_id),
    FOREIGN KEY(question_id,subject_id) REFERENCES question_participant(question_id,subject_id) ON DELETE CASCADE
);
CREATE TABLE answer_selection (
    question_id uuid NOT NULL,
    subject_id varchar(256) NOT NULL,
    option_id uuid NOT NULL,
    PRIMARY KEY(question_id,subject_id,option_id),
    FOREIGN KEY(question_id,subject_id) REFERENCES answer(question_id,subject_id) ON DELETE CASCADE,
    FOREIGN KEY(question_id,option_id) REFERENCES question_option(question_id,id)
);
CREATE INDEX answer_option_counts ON answer_selection(question_id,option_id);
CREATE TABLE command_receipt (
    activation_id uuid NOT NULL REFERENCES activation(id) ON DELETE CASCADE,
    subject_id varchar(256) NOT NULL,
    request_id uuid NOT NULL,
    quiz_id uuid REFERENCES quiz(id) ON DELETE SET NULL,
    kind varchar(64) NOT NULL,
    payload_hash bytea NOT NULL CHECK (octet_length(payload_hash)=32),
    outcome_code varchar(64) NOT NULL,
    http_status integer NOT NULL CHECK (http_status BETWEEN 200 AND 599),
    result_json jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(activation_id,subject_id,request_id)
);
CREATE INDEX receipt_retention ON command_receipt(created_at);
