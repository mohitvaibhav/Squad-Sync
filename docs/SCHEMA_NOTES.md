# Existing schema and routine inspection

Inspection date: **27 October 2026**. Database: `squad_sync`, local MySQL **26.7.0**. The ten tables, foreign keys, ENUM values and installed routine bodies were inspected using `SHOW CREATE TABLE`, `SHOW CREATE PROCEDURE`, `SHOW CREATE FUNCTION`, `SHOW CREATE TRIGGER`, `DESCRIBE`, metadata queries and SELECT. `scripts/inspect_database.sql` provides repeatable read-only commands.

No table, index, routine or trigger was created, altered, dropped or replaced by this implementation. No schema installation script is included.

## Columns used by the implementation

| Table | Relevant existing fields and relationships |
|---|---|
| Users | `user_id`, `full_name`, `email`, `department`, `bio`, `user_type` (`ADMIN` or `STUDENT`) |
| Skills | `skill_id`, `skill_name` |
| Events | `event_id`, `event_name`, `description`, `event_type`, `start_date`, `end_date`, `registration_deadline`, `max_team_size`, `status`, `created_by → Users` |
| Teams | `team_id`, `event_id → Events`, `leader_id → Users`, `team_name`, `team_bio`, `max_members`, `recruitment_status` |
| EventRegistrations | Composite primary key `(user_id, event_id)`; `registration_status`, `registered_at` |
| UserSkills | Composite primary key `(user_id, skill_id)` |
| Applications | `application_id`, `team_id → Teams`, `applicant_id → Users`, `application_message`, `status`, `applied_at`, `reviewed_at` |
| TeamMemberships | `membership_id`, `team_id → Teams`, `student_id → Users`, `joined_at`, `left_at` |
| Invitations | `invitation_id`, `team_id → Teams`, `invitee_id → Users`, message, status and timestamps; preserved, with no invitation editing module |
| RecruitmentPosts | `post_id`, `team_id → Teams`, `title`, `content`, `is_active`, `created_at` |

`Applications.status` is one of `PENDING`, `ACCEPTED`, `REJECTED`, `WITHDRAWN`. `Teams.recruitment_status` is `OPEN` or `CLOSED`. `Events.status` is `UPCOMING`, `OPEN`, `CLOSED`, or `COMPLETED`. Registration status is `REGISTERED` or `WITHDRAWN`.

All inspected tables use InnoDB. Team and event capacity constraints allow values from 2 to 20. `RecruitmentPosts.title` and `content` are NOT NULL. These actual constraints are used for input validation and the rollback demonstration.

## AcceptTeamApplication

Signature: `AcceptTeamApplication(IN p_application_id INT, IN p_leader_id INT)`.

The installed procedure starts its own transaction, locks the event and application/team records, and checks:

- The application exists and remains pending.
- The event and team are open for recruitment.
- The supplied leader is the designated leader.
- The applicant is a student and is not that team's leader.
- The applicant has a REGISTERED event registration.
- The applicant has no active membership in a team in the same event.
- The target team has not reached capacity.

It inserts a `TeamMemberships` row, marks the selected application ACCEPTED, and withdraws the student's other pending applications in that event. It commits and returns a result set containing `result='SUCCESS'`, `application_id`, `student_id`, and `accepted_team_id`. Its exception handler rolls back and re-signals the SQL error.

Java calls this routine with `CallableStatement` on a separate connection. It does not reimplement acceptance or place an outer JDBC transaction around a procedure that commits internally. The connection is set to READ COMMITTED before the call. This matters because the routine's initial ordinary SELECT precedes its event lock: subsequent counts must observe commits that occur while waiting for that lock.

The installed acceptance routine uses the event's OPEN status; it does not compare registration deadlines. New registrations and application submissions additionally check the deadline in the Java service's SQL. This distinction preserves the installed routine's behavior.

## GetAvailableSlots

Signature: `GetAvailableSlots(p_team_id INT) RETURNS INT`, with `READS SQL DATA`.

It finds the team's `max_members`, counts memberships with `left_at IS NULL`, and returns `GREATEST(0, max_members - active_count)`. An unknown team produces SQLState `45000`. Java uses the function in discovery, vacancy filtering, submission validation and reports.

## CheckTeamMembership

The installed trigger is `BEFORE INSERT ON TeamMemberships`. For a new active membership, it rejects an existing active membership in another team in the same event and rejects a full team. Historical rows with a non-null `left_at` do not consume active capacity.

The Java application neither disables the trigger nor changes these constraints. The stored procedure invokes it naturally when inserting the accepted membership.

## Runtime inspection and scope

`SchemaInspector` verifies the expected columns, required InnoDB tables, routine visibility and integer signatures, and trigger target/timing. It is a compatibility check, not a proof that an independently changed routine body has identical semantics. The actual bodies were inspected during implementation and exercised in integration tests. If a routine changes, inspect its definition again and rerun the opt-in integration suite.

There is no uniqueness constraint on pending `(team_id, applicant_id)` applications. Submission code therefore uses a transaction and the event row lock before checking duplicates. This protects cooperating application instances without altering the schema; it cannot constrain arbitrary SQL writers that ignore that protocol.

Integration tests use generated IDs from temporary rows and never reset auto-increment counters. Gaps in those counters after testing are expected and do not indicate missing sample records.

## User access management — 5 November 2026

The access menu uses the existing `Users.user_type` (`ADMIN`/`STUDENT`) and `Teams.leader_id`; no permission tables or authentication schema were added. The live user/team definitions were rechecked. There are no user/team triggers, and Teams has a unique `(event_id, leader_id)` key. A replacement leader must already be an active, registered student member and must not lead another team in that event.

Role updates lock the demonstration user directory before checking the acting administrator, target's expected role, and remaining administrator count. Leadership updates use the event/team lock order shared with recruitment, recheck the current leader and administrator, and retain both users' memberships. Event-management and student-registration/application checks lock the relevant user row so role changes are serialized with those checks. `Users` is now included in the runtime InnoDB compatibility requirement.
