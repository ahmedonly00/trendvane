-- Follow-up questions about one analysis and the checked answers. Owned through analyses.user_id.
CREATE TABLE analysis_messages (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, -- insertion order; both rows of a turn share created_at
    analysis_id       uuid        NOT NULL REFERENCES analyses (id) ON DELETE CASCADE,
    role              varchar(10) NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    content           text        NOT NULL CHECK (length(content) <= 4000),
    llm_model         varchar(100),
    llm_input_tokens  int,
    llm_output_tokens int,
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX analysis_messages_thread ON analysis_messages (analysis_id, id);
