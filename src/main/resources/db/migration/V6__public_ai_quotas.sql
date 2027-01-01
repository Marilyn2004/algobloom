-- Separate from learning data; counters are never reset on deployment.
CREATE TABLE coach_ai_budget (
 id integer PRIMARY KEY CHECK (id=1), reserved_microusd bigint NOT NULL DEFAULT 0 CHECK (reserved_microusd>=0));
INSERT INTO coach_ai_budget(id) VALUES (1);
CREATE TABLE coach_ai_daily (
 day date PRIMARY KEY, requests integer NOT NULL DEFAULT 0 CHECK (requests>=0));
CREATE TABLE coach_ai_visitors (
 id uuid PRIMARY KEY, messages integer NOT NULL DEFAULT 0 CHECK (messages>=0));
CREATE TABLE coach_ai_admitted_messages (
 visitor_id uuid NOT NULL REFERENCES coach_ai_visitors(id), message_id uuid NOT NULL,
 PRIMARY KEY(visitor_id,message_id));
