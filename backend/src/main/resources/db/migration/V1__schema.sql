CREATE TABLE roles (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 name text UNIQUE NOT NULL CHECK (name IN ('ADMIN','ANALYST','MANAGER')),
 description text NOT NULL
);
CREATE TABLE users (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 role_id bigint NOT NULL REFERENCES roles,
 username text UNIQUE NOT NULL, password_hash text NOT NULL,
 full_name text NOT NULL, email text UNIQUE NOT NULL,
 enabled boolean NOT NULL DEFAULT true, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE processes (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 name text UNIQUE NOT NULL, description text NOT NULL DEFAULT '',
 created_by bigint NOT NULL REFERENCES users, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE activities (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 process_id bigint NOT NULL REFERENCES processes ON DELETE CASCADE,
 code text NOT NULL, name text NOT NULL,
 normative_duration numeric CHECK (normative_duration >= 0),
 normative_waiting numeric CHECK (normative_waiting >= 0),
 normative_cost numeric CHECK (normative_cost >= 0),
 UNIQUE(process_id,code), UNIQUE(process_id,id)
);
CREATE TABLE resources (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 process_id bigint NOT NULL REFERENCES processes ON DELETE CASCADE,
 code text NOT NULL, name text NOT NULL, resource_type text NOT NULL,
 hourly_cost numeric NOT NULL CHECK (hourly_cost >= 0),
 UNIQUE(process_id,code), UNIQUE(process_id,id)
);
CREATE TABLE datasets (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 process_id bigint NOT NULL REFERENCES processes,
 uploaded_by bigint NOT NULL REFERENCES users,
 file_name text NOT NULL, status text NOT NULL DEFAULT 'IMPORTED' CHECK (status = 'IMPORTED'),
 uploaded_at timestamptz NOT NULL DEFAULT now(),
 source_type text NOT NULL CHECK (source_type IN ('CSV','DEMO')),
 UNIQUE(id,process_id)
);
CREATE TABLE resource_shifts (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 resource_id bigint NOT NULL, dataset_id bigint NOT NULL, process_id bigint NOT NULL,
 start_time timestamptz NOT NULL, end_time timestamptz NOT NULL CHECK (end_time > start_time),
 FOREIGN KEY (process_id,resource_id) REFERENCES resources(process_id,id),
 FOREIGN KEY (dataset_id,process_id) REFERENCES datasets(id,process_id) ON DELETE CASCADE,
 UNIQUE(dataset_id,resource_id,start_time,end_time)
);
CREATE TABLE process_instances (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 dataset_id bigint NOT NULL REFERENCES datasets ON DELETE CASCADE,
 external_order_id text NOT NULL,
 UNIQUE(dataset_id,external_order_id), UNIQUE(dataset_id,id)
);
CREATE TABLE event_logs (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 instance_id bigint NOT NULL, dataset_id bigint NOT NULL, process_id bigint NOT NULL,
 activity_id bigint NOT NULL, resource_id bigint NOT NULL,
 sequence_number integer NOT NULL CHECK (sequence_number > 0),
 start_time timestamptz NOT NULL, end_time timestamptz NOT NULL CHECK (end_time >= start_time),
 cost numeric NOT NULL CHECK (cost >= 0),
 FOREIGN KEY (dataset_id,instance_id) REFERENCES process_instances(dataset_id,id) ON DELETE CASCADE,
 FOREIGN KEY (dataset_id,process_id) REFERENCES datasets(id,process_id),
 FOREIGN KEY (process_id,activity_id) REFERENCES activities(process_id,id),
 FOREIGN KEY (process_id,resource_id) REFERENCES resources(process_id,id),
 UNIQUE(instance_id,sequence_number),
 UNIQUE(instance_id,activity_id,resource_id,start_time,end_time,cost)
);
CREATE TABLE analysis_sessions (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 dataset_id bigint NOT NULL REFERENCES datasets, created_by bigint NOT NULL REFERENCES users,
 status text NOT NULL CHECK (status IN ('PENDING','RUNNING','COMPLETED','FAILED')),
 parameters jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 completed_at timestamptz, error_message text, statistics jsonb
);
CREATE TABLE process_models (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 analysis_id bigint NOT NULL REFERENCES analysis_sessions,
 parent_model_id bigint, model_type text NOT NULL CHECK (model_type IN ('AS_IS','TO_BE')),
 version integer NOT NULL CHECK (version > 0),
 status text NOT NULL CHECK (status IN ('DRAFT','SUBMITTED','APPROVED','REJECTED','OBSERVED')),
 created_at timestamptz NOT NULL DEFAULT now(), forecast jsonb,
 UNIQUE(analysis_id,model_type,version), UNIQUE(analysis_id,id),
 FOREIGN KEY (analysis_id,parent_model_id) REFERENCES process_models(analysis_id,id),
 CHECK ((model_type='AS_IS' AND parent_model_id IS NULL AND status='OBSERVED') OR
        (model_type='TO_BE' AND parent_model_id IS NOT NULL AND status<>'OBSERVED'))
);
CREATE TABLE model_nodes (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 model_id bigint NOT NULL REFERENCES process_models ON DELETE CASCADE,
 activity_id bigint REFERENCES activities, code text NOT NULL, label text NOT NULL,
 node_type text NOT NULL CHECK (node_type IN ('START','ACTIVITY','END')),
 frequency numeric NOT NULL CHECK (frequency >= 0),
 avg_duration numeric NOT NULL CHECK (avg_duration >= 0),
 avg_cost numeric NOT NULL CHECK (avg_cost >= 0),
 UNIQUE(model_id,code), UNIQUE(model_id,id),
 CHECK ((activity_id IS NULL) = (node_type <> 'ACTIVITY'))
);
CREATE TABLE model_transitions (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 model_id bigint NOT NULL REFERENCES process_models ON DELETE CASCADE,
 source_node_id bigint NOT NULL, target_node_id bigint NOT NULL,
 frequency numeric NOT NULL CHECK (frequency >= 0),
 avg_waiting numeric NOT NULL CHECK (avg_waiting >= 0),
 FOREIGN KEY (model_id,source_node_id) REFERENCES model_nodes(model_id,id),
 FOREIGN KEY (model_id,target_node_id) REFERENCES model_nodes(model_id,id),
 UNIQUE(source_node_id,target_node_id)
);
CREATE TABLE kpi_results (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 model_id bigint NOT NULL REFERENCES process_models ON DELETE CASCADE,
 metric_code text NOT NULL, metric_value numeric CHECK (metric_value >= 0), unit text NOT NULL,
 UNIQUE(model_id,metric_code)
);
CREATE TABLE bottlenecks (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 model_id bigint NOT NULL REFERENCES process_models, node_id bigint, resource_id bigint REFERENCES resources,
 problem_type text NOT NULL, actual_value numeric NOT NULL, threshold_value numeric NOT NULL,
 deviation numeric NOT NULL CHECK (deviation BETWEEN 0 AND 1),
 frequency numeric NOT NULL CHECK (frequency BETWEEN 0 AND 1),
 score numeric NOT NULL CHECK (score BETWEEN 0 AND 1),
 severity text NOT NULL CHECK (severity IN ('LOW','MEDIUM','HIGH')), description text NOT NULL,
 FOREIGN KEY (model_id,node_id) REFERENCES model_nodes(model_id,id),
 CHECK ((node_id IS NULL) <> (resource_id IS NULL))
);
CREATE TABLE optimization_rules (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 problem_type text NOT NULL CHECK (problem_type IN ('DURATION','WAITING','REWORK','COST','UTILIZATION')),
 activity_code text, name text UNIQUE NOT NULL, description text NOT NULL,
 target_metric text NOT NULL CHECK (target_metric IN ('duration','waiting','rework','cost','resource_waiting')),
 default_effect numeric NOT NULL CHECK (default_effect BETWEEN 0 AND 1),
 estimated_cost numeric NOT NULL CHECK (estimated_cost >= 0), enabled boolean NOT NULL DEFAULT true,
 CHECK ((problem_type,target_metric) IN (('DURATION','duration'),('WAITING','waiting'),('REWORK','rework'),
                                        ('COST','cost'),('UTILIZATION','resource_waiting')))
);
CREATE TABLE recommendations (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 bottleneck_id bigint NOT NULL REFERENCES bottlenecks, rule_id bigint NOT NULL REFERENCES optimization_rules,
 expected_effect numeric NOT NULL CHECK (expected_effect BETWEEN 0 AND 1),
 implementation_cost numeric NOT NULL CHECK (implementation_cost >= 0),
 priority numeric NOT NULL CHECK (priority BETWEEN 0 AND 1), description text NOT NULL,
 target_metric text NOT NULL, UNIQUE(bottleneck_id,rule_id)
);
CREATE TABLE model_recommendations (
 model_id bigint NOT NULL REFERENCES process_models, recommendation_id bigint NOT NULL REFERENCES recommendations,
 applied_effect numeric NOT NULL CHECK (applied_effect BETWEEN 0 AND 1),
 implementation_cost numeric NOT NULL CHECK (implementation_cost >= 0),
 PRIMARY KEY (model_id,recommendation_id)
);
CREATE TABLE model_reviews (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 model_id bigint NOT NULL UNIQUE REFERENCES process_models, reviewer_id bigint NOT NULL REFERENCES users,
 decision text NOT NULL CHECK (decision IN ('APPROVED','REJECTED')),
 comment text NOT NULL CHECK (length(trim(comment)) > 0), reviewed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE audit_logs (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 user_id bigint REFERENCES users, action text NOT NULL, entity_type text NOT NULL,
 entity_id bigint, details jsonb NOT NULL DEFAULT '{}', created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON users(role_id);
CREATE INDEX ON processes(created_by);
CREATE INDEX ON datasets(process_id,uploaded_at DESC);
CREATE INDEX ON datasets(uploaded_by);
CREATE INDEX ON resource_shifts(process_id,resource_id);
CREATE INDEX ON event_logs(dataset_id,instance_id);
CREATE INDEX ON event_logs(process_id,activity_id);
CREATE INDEX ON event_logs(process_id,resource_id);
CREATE INDEX ON analysis_sessions(dataset_id,created_at DESC);
CREATE INDEX ON analysis_sessions(created_by);
CREATE INDEX ON process_models(parent_model_id);
CREATE INDEX ON model_nodes(activity_id);
CREATE INDEX ON model_transitions(target_node_id);
CREATE INDEX ON bottlenecks(model_id);
CREATE INDEX ON bottlenecks(resource_id);
CREATE INDEX ON bottlenecks(model_id,node_id);
CREATE INDEX ON recommendations(rule_id);
CREATE INDEX ON model_recommendations(recommendation_id);
CREATE INDEX ON model_reviews(reviewer_id);
CREATE INDEX ON audit_logs(user_id,created_at DESC);
CREATE INDEX ON audit_logs(created_at DESC);
