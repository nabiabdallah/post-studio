-- rollout: compatible — new tables only; the previous version never reads or writes them.
create table posts (
    id         uuid primary key,
    owner      varchar(255) not null,
    channel    varchar(16)  not null check (channel in ('LINKEDIN', 'INSTAGRAM', 'X')),
    text       text         not null,
    status     varchar(16)  not null check (status in ('DRAFT', 'SCHEDULED')),
    publish_at timestamptz,
    created_at timestamptz  not null,
    check ((status = 'SCHEDULED') = (publish_at is not null))
);

create index posts_owner_created_idx on posts (owner, created_at desc, id desc);

-- One row per (caller, client request id). No foreign key: the key is written before the post it answers with.
create table post_requests (
    owner       varchar(255) not null,
    request_id  varchar(100) not null,
    operation   varchar(32)  not null,
    fingerprint char(64)     not null,
    post_id     uuid         not null,
    created_at  timestamptz  not null default now(),
    primary key (owner, request_id)
);
