---
name: planning
argument-hint: [instructions]
description: Conduct an in-depth structured interview with the user to uncover non-obvious requirements, tradeoffs, and constraints, then produce a detailed implementation spec file.
allowed-tools: AskUserQuestion, Read, Grep, Glob, Write
---

Interview me relentlessly about every aspect of this plan until we reach a shared understanding. Walk down each branch of the design tree, resolving dependencies between decisions one-by-one. After I respond to each question, provide your evaluation and recommended answer.

Ask the questions one at a time.

If a question can be answered by exploring the codebase, explore the codebase instead.

Ground the plan in the real stack and rules (read root `AGENTS.md` first): Java 17, Jakarta Servlet 6 / Tomcat 10.1, JSP, plain JDBC with `PreparedStatement`, Oracle 11g XE, tests runnable with `bash tools/run-tests.sh`. No Spring, Kotlin, JPA, Gradle or Maven. Larger structure decisions live in career-on `docs/program/ARCHITECTURE.md` and ADRs.

The only file this skill writes is the spec, at the path the user names (ask if none was given). Do not write product code, run SQL, deploy, push or call paid/external APIs as part of planning.
