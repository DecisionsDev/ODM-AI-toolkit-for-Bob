# 🎯 ODM AI Toolkit

> **Transform business rules into intelligent decision services with AI assistants**

The ODM AI Toolkit gives your AI assistant the expertise of an IBM ODM developer. Its **ODM Builder skill** works in Claude, IBM Bob, and any agent that supports the open [Agent Skills](https://agentskills.io) format. It **creates** Decision Services from a specification and **evolves** the rule projects you already have, and it builds every change with the ODM rules compiler before calling the task done.

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![ODM](https://img.shields.io/badge/ODM-9.x-green.svg)](https://www.ibm.com/products/operational-decision-manager)
[![Agent Skill](https://img.shields.io/badge/Agent%20Skill-ODM%20Builder-orange.svg)](skills/odm-builder/SKILL.md)
[![IBM Bob](https://img.shields.io/badge/IBM%20Bob-compatible-0f62fe.svg)](https://bob.ibm.com)
[![Claude](https://img.shields.io/badge/Claude-compatible-d97757.svg)](https://docs.claude.com/en/docs/claude-code/skills)

---

## 📊 Why This Toolkit?

| Traditional Approach | With the ODM AI Toolkit |
|---------------------|-------------------|
| ⏱️ Days to weeks | ⚡ Minutes to hours |
| 📝 Manual coding | 🤖 The AI assistant generates everything |
| 🔧 Complex setup | 🎯 Copy one folder, the rules compiler installs itself |
| 📚 Steep learning curve | 💬 Natural language prompts, in any language |
| 🐛 Error-prone | ✅ Best practices built in and checked |
| 👨‍💻 Requires ODM expertise | 🤖 The AI assistant is the expert |

**ODM best practices, built in and checked:**

- **A build you can trust**: a task is done only when the rules compiler prints `BUILD SUCCESS`.
- **No hand-written XML**: the `odm` CLI generates `.ruleproject`, `.rfl`, `.dop` and the other files, with consistent UUIDs and cross-links. The AI writes only the Java classes, the BOM, the vocabulary and the rules.
- **Design review**: `odm check` reports what goes against ODM best practices, for example one action per rule, no `else` or priorities, Fastpath ruleflows, and decision table size.
- **The right rule order**: `odm deps` finds which rules read what other rules write, and `odm ruleflow` orders the ruleflow to match.
- **Tests you can run**: `odm test` turns test cases described in JSON into a Decision Center test suite, and `odm run-tests` runs it locally on the built ruleset, without Decision Center, on the same Decision Runner runtime Decision Center tests run on (installed with `odm decision-runner`).
- **Your project stays yours**: on an existing project, the skill keeps your structure, names and conventions. It asks before it imports or deploys anything.

**Who is it for?**

- **ODM developers**: skip the boilerplate and the build errors, and review a project in minutes.
- **Architects**: get consistent, reviewable projects that follow the same design rules across teams.
- **Business analysts**: turn a policy document into rules you can read, test and discuss with developers.

---

## 🛠️ What Is the ODM Builder Skill?

A skill is a folder that an AI agent loads when your request needs it. The [`skills/odm-builder`](skills/odm-builder/SKILL.md) folder contains:

- **`SKILL.md`**: the workflow and the rules that keep an ODM build green
- **Reference guides**: XOM, BOM, vocabulary, BAL, decision tables, ruleflows, deployment, read only when needed
- **The `odm` CLI** (`odm.jar`): scaffolds, checks, builds and exports rule projects. It needs only a JDK.

You don't need to select a mode or type a command. Ask about ODM, business rules or a rule project, in any language, and the agent uses the skill.

---

## 🔄 Two Ways to Work

### ✨ Create a Decision Service from a Specification

Give the agent a policy document or a description of your rules:

```
Generate an ODM rule project based on the Cross-Border Transaction Fraud Detection policy
in files/Cross-Border-Transaction-Fraud-Detection-Compliance-Policy.txt
```

You get a complete project that opens in ODM Rule Designer: the Java XOM, the BOM and its vocabulary, BAL rules and decision tables, the ruleflow, and the deployment configuration.

### 🔧 Evolve an Existing Rule Project

Point the agent at a rule project you already have:

```
In the loan validation rule project, add the state of residency to the borrower input data
and include a sample eligibility decision table showing that the loan request is not
accepted for the states in New England.
```

The agent reads the project first. It adds the field to the Java XOM, the BOM and the vocabulary, writes the decision table in the right rule package, places it in the ruleflow, and rebuilds. The rest of your project is left as it was.

More examples: [Use cases](docs/use-cases.md).

**See it in action:**

https://github.com/user-attachments/assets/46028c2d-fd19-4944-9fbc-2f49e324b333

---

## 🚀 Get Started

1. Clone the toolkit: `git clone https://github.com/DecisionsDev/ODM-AI-toolkit.git`
2. Copy `skills/odm-builder` into your agent's skills folder, for example `~/.claude/skills/` or `~/.bob/skills/`.
3. Start a new session and ask for a Decision Service, or point the agent at one of your rule projects.

You need a JDK that matches your ODM release (17 or 21). The skill installs the rules compiler on first use.

➡️ **[Full installation guide](docs/installation.md)**

---

## 📚 Documentation

| Page | Contents |
|---|---|
| [Installation](docs/installation.md) | Prerequisites, skill installation for Claude, IBM Bob and other agents, rules compiler, MCP server for deployment, roadmap |
| [Use cases](docs/use-cases.md) | Create from a specification, evolve an existing project, review, fix the rule order, test, deploy |
| [Test suites](docs/testing.md) | Write test cases in JSON, generate a Decision Center test suite, run it locally |
| [Reference](docs/reference.md) | `odm` CLI, skill reference guides, repository layout |
| [ODM Rule Designer Bob mode](docs/bob-mode.md) | The earlier Bob custom mode (legacy) |

---

## 🤝 Contributing

We welcome bug reports and fixes, new sample projects, documentation improvements and feature ideas. Please use the [GitHub issue tracker](https://github.com/DecisionsDev/ODM-AI-toolkit/issues).

For general ODM questions, visit the [ODM Community](https://community.ibm.com/community/user/automation/communities/community-home?CommunityKey=c0005a22-520b-4181-bfad-feffd8bdc022).

---

## 📄 License

[Apache 2.0](LICENSE)

© Copyright IBM Corporation 2026.

<div align="center">

**Built with ❤️ by the ODM Team**

</div>
