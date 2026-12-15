-- Baseline for the application tables (previously created by Hibernate ddl-auto).
-- Existing databases are baselined at version 1 (spring.flyway.baseline-version=1),
-- so this script only runs on a fresh database.
CREATE TABLE IF NOT EXISTS users (
    id               uuid PRIMARY KEY,
    github_id        bigint       NOT NULL UNIQUE,
    github_username  varchar(100) NOT NULL,
    display_name     varchar(200) NOT NULL,
    avatar_url       varchar(500),
    access_token     text         NOT NULL,
    token_scopes     varchar(500),
    created_at       timestamptz  NOT NULL
);

CREATE TABLE IF NOT EXISTS repositories (
    id               uuid PRIMARY KEY,
    user_id          uuid         NOT NULL,
    github_repo_id   bigint       NOT NULL,
    owner            varchar(100) NOT NULL,
    name             varchar(200) NOT NULL,
    full_name        varchar(300) NOT NULL,
    is_private       boolean      NOT NULL,
    default_branch   varchar(100) NOT NULL,
    language         varchar(100),
    html_url         varchar(500),
    description      text,
    index_status     varchar(20)  NOT NULL,
    indexed_at       timestamptz,
    chunk_count      integer      NOT NULL DEFAULT 0,
    files_total      integer      NOT NULL DEFAULT 0,
    files_processed  integer      NOT NULL DEFAULT 0,
    error_message    text,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    CONSTRAINT uk_repositories_user_github UNIQUE (user_id, github_repo_id)
);

CREATE TABLE IF NOT EXISTS chat_sessions (
    id             uuid PRIMARY KEY,
    user_id        uuid         NOT NULL,
    repository_id  uuid         NOT NULL,
    title          varchar(200) NOT NULL,
    created_at     timestamptz  NOT NULL
);

CREATE TABLE IF NOT EXISTS chat_messages (
    id          uuid PRIMARY KEY,
    session_id  uuid        NOT NULL,
    role        varchar(20) NOT NULL,
    content     text        NOT NULL,
    citations   text,
    created_at  timestamptz NOT NULL
);
