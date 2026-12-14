-- AI assistant (2026-12-14): answers how-to questions from the user manual and, where enabled, questions about the
-- records the user may already see, through the ad hoc report builder and the role dashboards (read-only). It is off
-- unless the server sets FAS_ASSISTANT_ENABLED; nothing is sent to the model provider while it is off.
-- CREATE SCHEMA must be alone in its batch, hence the GO separators.

CREATE SCHEMA ai;
GO

-- One conversation of one user. Only its owner reads it; archiving hides it from the list and keeps it on record.
CREATE TABLE ai.conversation (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ai_conversation PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ai_conversation_public UNIQUE,
    user_id     BIGINT           NOT NULL CONSTRAINT fk_ai_conversation_user REFERENCES iam.fas_user (id),
    title       NVARCHAR(200)    NOT NULL,
    archived    BIT              NOT NULL CONSTRAINT df_ai_conversation_archived DEFAULT 0,
    created_at  DATETIME2(3)     NOT NULL,
    updated_at  DATETIME2(3)     NOT NULL,
    row_version BIGINT           NOT NULL
);
CREATE INDEX ix_ai_conversation_user ON ai.conversation (user_id, archived, updated_at);

-- One question and its answer. api_messages holds the exchange with the model as sent and received (the question, any
-- read-only tool calls and their results, the answer), so the next question continues the same conversation unchanged.
CREATE TABLE ai.conversation_turn (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_ai_turn PRIMARY KEY,
    conversation_id BIGINT          NOT NULL CONSTRAINT fk_ai_turn_conversation REFERENCES ai.conversation (id),
    seq             INT             NOT NULL,
    question        NVARCHAR(MAX)   NOT NULL,
    answer          NVARCHAR(MAX)   NOT NULL,
    tools_used      NVARCHAR(1000)  NULL,          -- e.g. "run_report, my_dashboard"
    api_messages    NVARCHAR(MAX)   NOT NULL,      -- JSON array of the turn's messages
    model           NVARCHAR(100)   NOT NULL,
    input_tokens    BIGINT          NOT NULL,
    output_tokens   BIGINT          NOT NULL,
    created_at      DATETIME2(3)    NOT NULL,
    CONSTRAINT uq_ai_turn_seq UNIQUE (conversation_id, seq)
);

INSERT INTO iam.permission (code, module, description) VALUES
    ('ai:assistant:use', 'assistant', N'Ask the AI assistant how to use FAS and, where enabled, about the records you may already see');

-- For now only the Super Administrator uses the assistant (PCSO may grant ai:assistant:use to other roles later).
INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'SUPER_ADMIN', N'Super Administrator', N'Uses the AI assistant while it is being introduced. No financial, configuration or user rights.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'ai:assistant:use' FROM iam.role r WHERE r.code = 'SUPER_ADMIN';
