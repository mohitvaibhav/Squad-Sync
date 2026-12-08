# Terminal version validation

Date: 5 November 2026, Asia/Kolkata.

## Results

The executable JAR built successfully using cached Maven dependencies:

```sh
mvn -o -Dmaven.repo.local=.m2/repository package
mvn -o -Dmaven.repo.local=.m2/repository -DintegrationTests=true test
```

All 23 tests passed after adding user access management, with zero failures, errors or skipped tests in the integration run:

| Suite | Tests | Coverage |
|---|---:|---|
| CoreTest | 4 | Configuration, credential-safe errors, input validation, last-admin and stale-role policy |
| TerminalAppTest | 4 | Invalid menu input, user selection guard, submenu EOF, database error recovery, complete result display |
| DatabaseIntegrationTest | 15 | JDBC CRUD, procedure, transactions, registration, roles, reports, concurrency, access-management terminal workflows and fixture cleanup |

The packaged JAR's --check command connected to local MySQL and verified all ten tables, required columns, engines, routine signatures and membership trigger. Dashboard counts were retrieved successfully.

A scripted read-only terminal session listed users, cancelled selection, browsed events and teams, displayed recruitment reports and exited normally. It reported no errors. The unit tests separately exercised invalid input, missing user selection and a connection/configuration failure.

The access-management tests verified persistent promotion/demotion, blocked student attempts to change roles, loss of event-editing access after demotion, rejection of stale reviewed roles, and concurrent administrator revocations. Leadership tests checked active membership, student role and event registration, then verified that the former leader lost demonstration-post permissions and the new leader gained them. Terminal sessions exercised confirmed and cancelled role changes, end-of-input before confirmation, self-demotion followed by a denied admin action, and confirmed/cancelled leadership transfers. All role and leadership updates in these checks used temporary fixture users and teams. The post-cleanup snapshot of all ten tables matched the pre-test snapshot.

## Limits

Maven clean initially failed because its uncached plugin could not be downloaded with network access restricted. Generated output was removed locally, then the offline package build succeeded. Local JDBC access required running the checks outside the network sandbox.

The database integration tests use temporary fixtures and verify pre-existing rows after cleanup. Auto-increment counters may advance. The new access-management write prompts were exercised end-to-end; other terminal write prompts rely on service integration tests. The last-admin rule was checked using isolated in-memory user lists to avoid demoting real administrators. The Swing implementation, Swing tests and old screenshots were removed.

The terminal interface replaces the previous GUI requirement at the user's request. The remaining JDBC requirements are mapped in JDBC_Explanation.md. User selection is for demonstration, not authentication.
