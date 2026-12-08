# SquadSync JDBC implementation

Student ID: S20250010275

The program uses Java 17 and MySQL Connector/J. It runs entirely in a terminal. Main starts TerminalApp, which reads complete lines using Scanner. Each menu uses a loop and a switch statement. Option 0 returns to the previous menu or exits. The user menu lists all existing users and selects one by database ID.

## Connection and queries

DatabaseConnection reads the external database.properties file and opens a connection using DriverManager. The service uses try-with-resources to close connections, statements and result sets. The database must already contain the project schema and stored objects.

SquadSyncService contains the SQL. PreparedStatement placeholders keep entered values separate from SQL text. DataTable.read obtains column labels from ResultSetMetaData, loops through ResultSet rows and copies their values. TerminalApp prints each record with its column labels, including full descriptions and messages.

## CRUD

INSERT is demonstrated by submitting an application and creating an inactive demo post. Generated keys return the new record ID. SELECT retrieves users, events, teams, applications and reports. UPDATE edits a pending application message; administrators can also edit events they created. DELETE removes only inactive demonstration posts created in the current session and owned by the selected team leader.

Registration, application submission and event management retain their role, ownership, deadline and capacity checks. Selecting a user is a demonstration feature, not authentication.

## Routines and transactions

acceptApplication calls AcceptTeamApplication with a CallableStatement. The installed procedure creates the membership and updates application statuses. GetAvailableSlots is called in SELECT queries. The existing membership trigger remains active.

The transaction helper disables auto-commit, commits successful operations and rolls back failures. It restores the original connection settings. Submission locks the event row to prevent concurrent duplicate pending submissions.

The COMMIT demonstration inserts, updates and deletes a temporary post in one transaction. The ROLLBACK demonstration inserts a post, deliberately attempts a NULL title, then rolls back after MySQL rejects the update. Both paths check that the temporary post is absent.

## Error handling

Invalid numbers and dates are requested again. Empty input streams exit cleanly. SQL and validation errors are displayed through Errors.message, and the main menu remains available. Writes require confirmation before execution. Credentials and raw driver connection details are not printed.

## Requirement mapping

| Requirement | Implementation |
|---|---|
| MySQL connection and external credentials | DatabaseConnection.open |
| PreparedStatement INSERT | submitApplication, createDemoPost |
| PreparedStatement SELECT | service query methods |
| PreparedStatement UPDATE | updateApplication, saveEvent |
| PreparedStatement DELETE | deleteDemoPost |
| CallableStatement | acceptApplication |
| Auto-commit, commit and rollback | demonstrateTransaction, transaction helper |
| ResultSet retrieval and display | DataTable.read, TerminalApp.printTable |
| SQLException handling | service methods, Errors.message |
| Resource cleanup | try-with-resources |
| Terminal interface replacing GUI | TerminalApp switch-based menus |

Build with Maven package and run java -jar target/squadsync-jdbc.jar. Add --check to inspect connectivity and schema compatibility. Unit tests need no database; opt-in integration tests use temporary records and clean them up.
