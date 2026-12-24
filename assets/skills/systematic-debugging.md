---
id: systematic-debugging
name: Systematic debugging
description: Diagnose reproducible defects and verify the smallest causal fix.
instructions: Reproduce, capture exact errors, rank hypotheses, trace cause, change one thing and rerun checks.
allowedTools: [workspace_read, workspace_list, web_fetch]
maxSteps: 3
---
# Systematic debugging
Separate facts from hypotheses. Trace failing values through producers and consumers. Identify the first causal defect and define a regression check. Never hide failures behind broad catches or disabled tests.
