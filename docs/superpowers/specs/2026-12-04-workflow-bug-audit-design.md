# Workflow bug audit — design

## Intent
Find real business-logic bugs in CampusStay, one workflow at a time, and fix them. Not documentation: every
reported bug must be proven, and every fix ships with a test that was red first.

## Goals / non-goals / anti-goals
- Goal: per workflow, a map of actors, steps, branches, exceptions and races, then proven bugs fixed in one PR.
- Goal: also list design points worth changing (not bugs) with a recommendation; the user decides.
- Non-goal: refactoring, restyling, new features beyond what a fix needs.
- Anti-goal: reporting suspected bugs as bugs; touching production data to prove something.

## Approach (chosen: A)
- A, chosen: read the code (services, SQL, jobs, screens), list branches and exceptions, prove each suspicion on the
  local backend or with a red integration test, report, fix after the user approves the list.
- B, rejected: read all 15 workflows first, verify later (faster overview, mixes false positives into the list).
- C, used only as a technique inside A: role-play on demo stages, double submits, demo-clock jumps.

## Order
5 Payments and forfeits → 4 Review, assignment run, commit → 9 Term transition → 11 Check-out, damage, refunds →
10 Utility → 1 Accounts → 2 Term setup → 3 Application → 6 Door codes and check-in → 7 Maintenance →
8 Room change and swaps → 12 Inspections → 13 Family Day → 14 Staff shifts and workload → 15 Notifications,
assistant, demo clock.

## Per-workflow report (one chat message)
1. Actors and what each does; steps with endpoints, tables, events, jobs.
2. Branches, exceptions, concurrent actions, clock jumps.
3. Proven bugs: severity, how proven (test id / local repro), proposed fix.
4. Design points worth changing (not bugs), each with a recommendation.
5. Fix after approval: TDD, `mvn verify` / `npm run build`, one PR per workflow, merge with owner bypass after asking.

## Constraints
Repo rules (CLAUDE.md): no edits to applied migrations (next V174+), no secrets, no real people's data, tests named
TC-<CODE>-NNN, production read-only unless the user approves a write.
