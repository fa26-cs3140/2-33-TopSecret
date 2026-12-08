# Member C week-two verification

December 4, 2026. Integrated team main at aa7fd6a. The web navigation and terminal menu check the recipient's stored unread state at display time. Opening a web message or printing a message in the terminal inbox marks it read. The web audit accepts an exact username and either date direction. Equal timestamps are ordered by ID.

Gradle's offline check and jar tasks passed. All 795 tests passed and JaCoCo reported 481 of 481 methods covered.

An agent-run system test started the executable JAR with temporary credentials and a fresh database. Ghost signed into the browser before an admin delivered a message through a separate terminal process. Ghost's next search page showed the notice. The admin menu showed no notice. Opening Ghost's terminal inbox cleared the notice on the next terminal menu and browser page.

After reads by both users, the admin filtered the audit to their username and checked the returned rows in both date directions. Ghost's attempt to view the audit returned HTTP 403.

## Personal system test — Rohan

On December 8, 2026, Rohan ran `python3 /tmp/hw8-c-system.py` against the packaged JAR at commit `113362a` and confirmed the test passed. The run checked recipient-only message notices across sessions, clearing the notice after reading in the terminal, administrator audit filtering and date ordering, and denial of audit access for a standard user.
