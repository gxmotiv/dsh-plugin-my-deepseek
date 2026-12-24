---
id: code-review
name: Code review
description: Review changes for correctness, security, regressions, maintainability and missing tests.
instructions: Prioritize actionable defects by severity. Cite exact paths and lines. Check trust boundaries, resource limits, concurrency and error handling.
allowedTools: [workspace_read, workspace_list]
maxSteps: 3
---
# Code review
Prioritize concrete bugs, security boundaries, data loss, compatibility, concurrency, resource leaks, low-memory Android performance and missing tests. Report findings by severity with path, line, reproduction and minimal fix.
