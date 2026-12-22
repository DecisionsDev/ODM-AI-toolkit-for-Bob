# Reference

[← Back to README](../README.md)

- [The `odm` CLI](#the-odm-cli)
- [Skill reference guides](#skill-reference-guides)
- [Repository layout](#repository-layout)
- [Learn more](#learn-more)

---

## The `odm` CLI

The skill comes with a small Java CLI, [`skills/odm-builder/scripts/odm.jar`](../skills/odm-builder/scripts/). It needs only a JDK (no Python or Maven). The agent runs it for you, and you can run it yourself:

```bash
odm() { java -jar skills/odm-builder/scripts/odm.jar "$@"; }
```

| What it does | Commands |
|---|---|
| **Set up**: find the JDK and install the rules compiler | `odm jdk`, `odm compiler` |
| **Generate the XML files**: `.ruleproject`, `.rfl`, `.dop`, `.var`, build `.properties`, with consistent UUIDs and cross-links | `odm init`, `odm rule`, `odm ruleflow`, `odm uuid` |
| **Build**: compile the XOM for `--release 17`, so it runs on any ODM 9.x RES, then build the RuleApp, which embeds the XOM. A task is done only on `BUILD SUCCESS` | `odm xom`, `odm build` |
| **Check**: UUIDs, links, file names, BAL, and design best practices | `odm check` |
| **Order the rules**: find which rules write what other rules read, and flag rules that read a value before it is written | `odm deps`, `odm ruleflow` |
| **Test**: generate a Decision Center test suite from JSON test cases, and run it locally on the built ruleset ([how](testing.md)) | `odm test`, `odm run-tests` |
| **Export**: package the rule project and its managed XOM library for Decision Center | `odm export` |

Deployment to Decision Center and to the RES console goes through the ODM Management MCP Server: see [Installation, step 4](installation.md#4-optional-configure-deployment).

---

## Skill Reference Guides

The agent reads these guides when a task needs them. You can read them too.

| Guide | Covers |
|---|---|
| [`SKILL.md`](../skills/odm-builder/SKILL.md) | Workflow, build-breaking rules, error → fix table |
| [`prerequisites.md`](../skills/odm-builder/references/prerequisites.md) | Installing and locating the rules compiler, JDK alignment |
| [`xom.md`](../skills/odm-builder/references/xom.md) | Java XOM conventions, Jackson, computed properties |
| [`bom-format.md`](../skills/odm-builder/references/bom-format.md) | BOM syntax and annotations |
| [`vocabulary-and-bal.md`](../skills/odm-builder/references/vocabulary-and-bal.md) | Vocabulary syntax and BAL constraints |
| [`decision-tables.md`](../skills/odm-builder/references/decision-tables.md) | Decision tables |
| [`ruleflow-design.md`](../skills/odm-builder/references/ruleflow-design.md) | Rule dependencies and ruleflow design |
| [`best-practices.md`](../skills/odm-builder/references/best-practices.md) | The design best practices checked by `odm check` |
| [`testing.md`](../skills/odm-builder/references/testing.md) | Test suites: `odm test` JSON cases, running them locally with `odm run-tests`, Decision Center Tests tab |
| [`decision-center-deployment.md`](../skills/odm-builder/references/decision-center-deployment.md) | Export and deploy to Decision Center |
| [`decision-server-console-deployment.md`](../skills/odm-builder/references/decision-server-console-deployment.md) | Deploy a RuleApp to the RES console |

---

## Repository Layout

```
ODM-AI-toolkit/
├── README.md
├── AGENTS.md                      # Points agents to the skill
├── docs/                          # Installation, use cases, testing, reference, Bob mode
├── skills/
│   └── odm-builder/               # ODM Builder skill
│       ├── SKILL.md               # Skill entry point
│       ├── references/            # Guides loaded on demand
│       ├── scripts/               # odm CLI (odm.jar + Odm.java source)
│       ├── assets/templates/      # File templates (decision tables…)
│       └── schemas/               # Optional ODM metamodels, copied from a licensed ODM install (not committed)
├── sample_projects/               # Sample Decision Services
├── files/
│   ├── custom_modes.yaml          # ODM Rule Designer Bob mode (legacy)
│   └── *.txt                      # Sample policy documents
├── .bob/                          # Bob rules (ask, plan, agent) that point to the skill
├── buildcommand/                  # Rules compiler, installed locally (licensed, not committed)
├── tools/                         # Utilities (rule project report generator)
└── images/                        # Screenshots
```

---

## Learn More

- **[Agent Skills](https://agentskills.io)**: the open skill format
- **[Claude Skills](https://docs.claude.com/en/docs/claude-code/skills)**: using skills in Claude
- **[Bob Documentation](https://bob.ibm.com/docs)**: official IBM Bob documentation
- **[ODM Report Generator](../tools/README-ODM-REPORT-GENERATOR.md)**: generate a Markdown report of a rule project
