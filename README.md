# SquadSync JDBC

A Java 17 terminal application for the existing MySQL `squad_sync` database. It uses numbered menus, switch cases, Scanner input and JDBC. There is no GUI.

## Setup and run

You need Java 17+, Maven and a running MySQL database with the project's existing tables, `AcceptTeamApplication`, `GetAvailableSlots` and `CheckTeamMembership`. The application does not create or change the schema.

Keep the existing `database.properties`. On another machine, copy `src/main/resources/database.properties.example` to `database.properties` and enter the MySQL credentials. Credentials are excluded from the submission archive.

```sh
mvn -Dmaven.repo.local=.m2/repository package
java -jar target/squadsync-jdbc.jar
```

Check the connection and database objects without opening a menu:

```sh
java -jar target/squadsync-jdbc.jar --check
```

For a configuration file in another location:

```sh
java -Dsquadsync.config=/absolute/path/database.properties -jar target/squadsync-jdbc.jar
```

## Menus

1. List / change user: lists every existing user's ID, name and role. Enter an ID to select that user. This is a demonstration selector, not password authentication.
2. Dashboard: displays student, event, team, pending-application and active-membership counts.
3. Events: lists events, shows an event's teams, registers students, and lets administrators create or edit their own events.
4. Teams: lists all teams, searches names, filters by event or vacancies, and submits applications.
5. My applications: displays history and updates pending messages.
6. Leader recruitment: lists the selected user's teams and applicants; accepts an application through the stored procedure.
7. Recruitment reports: displays application totals and available slots.
8. JDBC demonstrations: creates and deletes session-owned inactive posts and demonstrates COMMIT and ROLLBACK.
9. User roles & access: view permissions, let administrators change Student/Admin roles, and transfer team leadership to eligible members.

Enter 0 to return from a submenu or exit from the main menu. Invalid numeric input is requested again. Dates use YYYY-MM-DD. Database errors return you to the main menu. Read operations work without selecting a user; user-specific actions require one. Service methods check roles and ownership.

Changes ask for confirmation. Applications, registrations, acceptances and event edits persist in MySQL. Delete demonstration posts in the same session that created them. Both transaction demonstrations remove their temporary post; rolled-back inserts can still consume auto-increment IDs.

## Changing roles and permissions

Use **1. List / change user** to select an existing `ADMIN`, then open **9. User roles & access**:

1. **View my permissions** shows what the selected user can do. Students can use this option too.
2. **View users and permissions** lists users, roles, teams led and events owned. Enter a user ID to inspect their permissions.
3. **Change a user's role** lets you select a user and choose `1. STUDENT` or `2. ADMIN`. Review the named user and old/new role, then enter `y` to save. Enter `0` at selection prompts or decline confirmation to cancel.
4. **Transfer team leadership** lists teams and eligible replacement leaders. The replacement must be a student, an active member of that team, registered for its event, and not already lead another team in the same event. The former leader keeps their membership and loses leader actions for that team.

| Access | STUDENT | ADMIN | Assigned team leader |
|---|---|---|---|
| Browse events, teams and reports | Yes | Yes | Yes |
| Register and apply | Subject to eligibility | No | Subject to STUDENT role and eligibility |
| Create/edit events | No | Create; edit own events | Depends on ADMIN role |
| Change user roles or transfer leadership | No | Yes | Depends on ADMIN role |
| Accept applicants/manage demonstration posts | Only for teams they lead | Only for teams they lead | Assigned teams only |

Role changes update the existing `Users.user_type`; leadership changes update `Teams.leader_id`. Changes persist after restarting. Service methods recheck current roles and ownership, protect the last administrator from demotion, and reject updates if the reviewed role or leader has changed in another session. Self-demotion refreshes the selected user's displayed role immediately. Existing records and ownership are retained; a demoted administrator can no longer edit their events until promoted again.

These are application roles, not MySQL account privileges or configurable per-action permission switches. The user selector remains a supervised demonstration rather than password authentication.

## JDBC requirements

The implementation includes external credentials, Connection, PreparedStatement CRUD, generated keys, CallableStatement, a stored function, ResultSet display, commit, rollback, SQLException handling and try-with-resources. Terminal menus replace the former GUI requirement as requested. Existing database foreign keys, routines and business checks remain in use.

## Tests and submission

```sh
mvn -Dmaven.repo.local=.m2/repository test
# Optional: writes temporary fixture data and cleans it up
mvn -Dmaven.repo.local=.m2/repository -DintegrationTests=true test
python3 scripts/package_submission.py
```

The archive is `S20250010275_2_DBMSProject_JDBC.zip`. It excludes credentials, compiled output and downloaded dependencies.

`Main.java` starts the program. `TerminalApp.java` contains the menus and input handling. `SquadSyncService.java` contains the SQL and business rules. `DatabaseConnection.java` loads configuration. `DataTable.java` reads result sets. `SchemaInspector.java` checks database compatibility. `Errors.java` formats errors.
