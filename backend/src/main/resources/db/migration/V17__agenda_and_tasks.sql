CREATE TABLE agenda_tasks (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id),
    responsible_user_id uuid REFERENCES users(id),
    title varchar(180) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 180),
    description varchar(3000) NOT NULL DEFAULT '',
    category varchar(24) NOT NULL DEFAULT 'GENERAL' CHECK (category IN ('GENERAL','PROCUREMENT','OPPORTUNITY','PROPOSAL','DOCUMENT','CONTRACT','MEETING','OTHER')),
    priority varchar(10) NOT NULL DEFAULT 'MEDIUM' CHECK (priority IN ('LOW','MEDIUM','HIGH','URGENT')),
    starts_on date,
    due_on date,
    due_time time,
    status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','IN_PROGRESS','COMPLETED','CANCELLED')),
    labels jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(labels)='array'),
    notes varchar(4000) NOT NULL DEFAULT '',
    source_module varchar(16) CHECK (source_module IS NULL OR source_module IN ('PROCUREMENT','OPPORTUNITY','PROPOSAL','DOCUMENT','CONTRACT','CHECKLIST')),
    source_record_id uuid,
    recurrence varchar(10) NOT NULL DEFAULT 'NONE' CHECK (recurrence IN ('NONE','DAILY','WEEKLY','MONTHLY')),
    recurrence_until date,
    reminder_minutes integer CHECK (reminder_minutes IS NULL OR reminder_minutes IN (0,15,60,1440,10080)),
    notify_email boolean NOT NULL DEFAULT false,
    simulated boolean NOT NULL DEFAULT false,
    archived_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    CHECK ((source_module IS NULL)=(source_record_id IS NULL)),
    CHECK (due_on IS NULL OR starts_on IS NULL OR due_on>=starts_on),
    CHECK (recurrence='NONE' OR due_on IS NOT NULL),
    CHECK (recurrence_until IS NULL OR due_on IS NULL OR recurrence_until>=due_on)
);
CREATE INDEX agenda_tasks_personal_list_idx ON agenda_tasks(personal_workspace_id,archived_at,status,due_on,id) WHERE personal_workspace_id IS NOT NULL;
CREATE INDEX agenda_tasks_business_list_idx ON agenda_tasks(business_id,archived_at,status,due_on,id) WHERE business_id IS NOT NULL;
CREATE INDEX agenda_tasks_reminder_idx ON agenda_tasks(status,due_on,due_time) WHERE archived_at IS NULL AND reminder_minutes IS NOT NULL;
CREATE INDEX agenda_tasks_source_idx ON agenda_tasks(source_module,source_record_id) WHERE source_record_id IS NOT NULL;

CREATE TABLE agenda_task_subtasks (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES agenda_tasks(id) ON DELETE CASCADE,
    title varchar(180) NOT NULL CHECK (char_length(btrim(title)) BETWEEN 1 AND 180),
    completed boolean NOT NULL DEFAULT false,
    sort_order integer NOT NULL CHECK (sort_order>=0),
    UNIQUE(task_id,sort_order)
);
CREATE INDEX agenda_task_subtasks_task_idx ON agenda_task_subtasks(task_id,sort_order);

CREATE TABLE agenda_task_occurrences (
    task_id uuid NOT NULL REFERENCES agenda_tasks(id) ON DELETE CASCADE,
    occurrence_on date NOT NULL,
    status varchar(12) NOT NULL CHECK (status IN ('COMPLETED','CANCELLED')),
    actor_user_id uuid NOT NULL REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(task_id,occurrence_on)
);

CREATE TABLE agenda_task_history (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES agenda_tasks(id) ON DELETE CASCADE,
    actor_user_id uuid NOT NULL REFERENCES users(id),
    event_type varchar(24) NOT NULL CHECK (event_type IN ('CREATED','UPDATED','DUPLICATED','COMPLETED','REOPENED','ARCHIVED','RESTORED','OCCURRENCE_COMPLETED','OCCURRENCE_REOPENED')),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details)='object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX agenda_task_history_timeline_idx ON agenda_task_history(task_id,created_at DESC,id);

CREATE TABLE agenda_notifications (
    id uuid PRIMARY KEY,
    personal_workspace_id uuid REFERENCES personal_workspaces(id) ON DELETE CASCADE,
    business_id uuid REFERENCES businesses(id) ON DELETE CASCADE,
    task_id uuid NOT NULL REFERENCES agenda_tasks(id) ON DELETE CASCADE,
    recipient_user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    occurrence_on date NOT NULL,
    reminder_minutes integer NOT NULL,
    dedupe_key varchar(240) NOT NULL UNIQUE,
    title varchar(180) NOT NULL,
    body varchar(500) NOT NULL,
    email_queued boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz,
    CHECK (num_nonnulls(personal_workspace_id,business_id)=1),
    UNIQUE(task_id,occurrence_on,reminder_minutes,recipient_user_id)
);
CREATE INDEX agenda_notifications_inbox_idx ON agenda_notifications(recipient_user_id,created_at DESC,read_at);

ALTER TABLE notification_outbox DROP CONSTRAINT notification_outbox_event_type_check;
ALTER TABLE notification_outbox ADD CONSTRAINT notification_outbox_event_type_check CHECK (event_type IN (
    'EMAIL_VERIFICATION','EMAIL_VERIFICATION_RESENT','PASSWORD_RECOVERY_OTP','PASSWORD_CHANGED',
    'BUSINESS_INVITATION','MONITORING_MATCH','MONITORING_DIGEST','DOCUMENT_EXPIRY','CONTRACT_ALERT','AGENDA_TASK_REMINDER'
));
