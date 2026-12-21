# Installation

[← Back to README](../README.md)

This page installs the **ODM Designer skill**. For the earlier Bob custom mode, see [ODM Rule Designer Bob mode (legacy)](bob-mode.md).

- [Prerequisites](#prerequisites)
- [1. Get the toolkit](#1-get-the-toolkit)
- [2. Install the skill](#2-install-the-skill)
- [3. Rules compiler: nothing to do](#3-rules-compiler-nothing-to-do)
- [4. Optional: configure deployment](#4-optional-configure-deployment)
- [5. Open a project in Rule Designer](#5-open-a-project-in-rule-designer)
- [Roadmap](#roadmap)

---

## Prerequisites

- **An AI assistant**: [IBM Bob](https://bob.ibm.com/docs/ide/getting-started/install), [Claude](https://docs.claude.com/en/docs/claude-code), or another agent that supports [Agent Skills](https://agentskills.io)
- **Java**: the JDK matching your ODM release. Only ODM 9.x is supported:

  | ODM | Rules compiler JDK | XOM `--release` |
  |---|---|---|
  | 9.0.x | 17 | 17 |
  | 9.5.x, 9.6.x | 21 | 17 |

  Set `ODM_JAVA_HOME` if that JDK isn't your default. IBM Semeru OpenJ9 is recommended. The skill picks the JDK for you from the compiler's ODM release.
- **ODM Rule Designer** (optional, to open the projects): [install here](https://github.com/DecisionsDev/ruledesigner#installation)
- **Docker or Podman** (optional): to fetch the rules compiler when you have no local ODM installation

---

## 1. Get the toolkit

```bash
git clone https://github.com/DecisionsDev/ODM-AI-toolkit.git
```

---

## 2. Install the skill

A skill is a folder with a `SKILL.md` file. To install it, copy (or symlink) the `skills/odm-builder` folder into your agent's skills directory. You can install it:

- **per project**: available only in that project, and you can commit it with the project so your team gets it too
- **for all projects**: available in every project on your machine

### Claude

| Scope | Skills directory |
|---|---|
| Per project | `<project>/.claude/skills/` |
| All projects | `~/.claude/skills/` |

```bash
# For all projects
mkdir -p ~/.claude/skills
cp -R ODM-AI-toolkit/skills/odm-builder ~/.claude/skills/

# Or for one project only
mkdir -p <project>/.claude/skills
cp -R ODM-AI-toolkit/skills/odm-builder <project>/.claude/skills/
```

To use a symlink instead of a copy, so that a `git pull` of the toolkit updates the skill:

```bash
ln -s "$(pwd)/ODM-AI-toolkit/skills/odm-builder" ~/.claude/skills/odm-builder
```

**Check that it loaded:** start a new Claude session (skills are discovered at startup) and run `/skills`, or ask *"What skills do you have?"*. `odm-builder` should be listed.

### IBM Bob

| Scope | Skills directory |
|---|---|
| Per project | `<project>/.bob/skills/` |
| All projects | `~/.bob/skills/` |

```bash
# For all projects
mkdir -p ~/.bob/skills
cp -R ODM-AI-toolkit/skills/odm-builder ~/.bob/skills/

# Or for one project only
mkdir -p <project>/.bob/skills
cp -R ODM-AI-toolkit/skills/odm-builder <project>/.bob/skills/
```

**Check that it loaded:** reload the Bob window, then ask *"What skills do you have?"*. `odm-builder` should be listed. See the [Bob documentation](https://bob.ibm.com/docs) for more about skills in Bob.

**Set LLM attribution to Git Notes.** Otherwise Bob adds `<!-- Made with Bob -->` at the end of the generated XML files, which breaks the ODM build:

1. Open Bob settings (gear icon ⚙️ in the upper right)
2. Select **Editor** in the left panel
3. Select **Git Notes** for **LLM attribution**

![LLM attribution](../images/LLM_attribution.png)

This repository's [`.bob/rules-*/AGENTS.md`](../.bob/rules-agent/AGENTS.md) files also tell Bob's Agent, Plan and Ask modes to follow the skill.

### Other agents

Any agent that supports the open [Agent Skills](https://agentskills.io) format can use the skill. Copy the `odm-builder` folder into the skills directory given in your agent's documentation.

### Using the skill

You don't need a mode or slash command. The agent loads the skill when you ask about IBM ODM, business rules, BOM/XOM/BAL, ruleflows or deployment, in any language. See [Use cases](use-cases.md) for example prompts.

---

## 3. Rules compiler: nothing to do

The skill checks for the rules compiler before it writes any code. If none is found, it installs one into `<project>/buildcommand/rules-compiler/`, either copied from `$ODM_HOME` or extracted from the ODM Docker image (`icr.io/cpopen/odm-k8s/odm`, no server started). To pin an ODM release, name it in your prompt (for example "use ODM 9.5"). The skill then runs the compiler on the exact JDK that release requires.

You can also run the check yourself:

```bash
java -jar skills/odm-builder/scripts/odm.jar jdk        # the jar used, its ODM release, and the JDK
java -jar skills/odm-builder/scripts/odm.jar compiler --dir <project-root> [--tag 9.5]
```

> `buildcommand/` is licensed IBM software: don't commit it.

Details and manual fallbacks: [`references/prerequisites.md`](../skills/odm-builder/references/prerequisites.md).

---

## 4. Optional: configure deployment

The skill deploys to Decision Center and to the Rule Execution Server (RES) console through the [ODM Management MCP Server](https://github.com/DecisionsDev/ibm-odm-management-mcp-server). Without it, the agent gives you the archive path and the manual steps.

By default, the server publishes **every** Decision Center REST operation as a tool, plus every RES console operation when `--res-url` is set. That's more than 200 tools, and their schemas are sent to the model with every request. A deployment can then stop with:

```
Stopped: context limit reached and compaction was unable to reduce the context enough to continue.
```

Publish only the tools the deployment needs with `--tools`:

| Deployment | Tools |
|---|---|
| Decision Center | `decisionServices` `branches` `decisionServicesImport` `branchImport` `deploymentConfigurations` `servers` `deploy` `DeploymentReport` |
| RES console (needs `--res-url`) | `getRuleApps` `getRuleApp` `deployRuleAppArchive` `getRulesets` `getRuleset` |

**IBM Bob** (`~/.bob/settings/mcp.json`, or `.bob/mcp.json` in the project):

```json
{
  "mcpServers": {
    "ibm-odm-management-mcp-server": {
      "command": "uvx",
      "args": [
        "--from", "git+https://github.com/DecisionsDev/ibm-odm-management-mcp-server",
        "ibm-odm-management-mcp-server",
        "--url", "http://localhost:9060/decisioncenter-api",
        "--res-url", "http://localhost:9060/res",
        "--username", "odmAdmin",
        "--tools",
          "decisionServices", "branches", "decisionServicesImport", "branchImport",
          "deploymentConfigurations", "servers", "deploy", "DeploymentReport",
          "getRuleApps", "getRuleApp", "deployRuleAppArchive", "getRulesets", "getRuleset"
      ],
      "env": { "ODM_PASSWORD": "<password>" }
    }
  }
}
```

**Claude**:

```bash
claude mcp add ibm-odm-management-mcp-server -e ODM_PASSWORD=<password> -- \
  uvx --from git+https://github.com/DecisionsDev/ibm-odm-management-mcp-server \
  ibm-odm-management-mcp-server \
  --url http://localhost:9060/decisioncenter-api --res-url http://localhost:9060/res \
  --username odmAdmin \
  --tools decisionServices branches decisionServicesImport branchImport \
          deploymentConfigurations servers deploy DeploymentReport \
          getRuleApps getRuleApp deployRuleAppArchive getRulesets getRuleset
```

Restart the MCP server after you change its configuration. More tips:

- If you deploy to only one target, keep only that target's row of tools. For Decision Center only, also drop `--res-url`.
- Disable the MCP servers you don't need for ODM work: each one adds its own tool schemas.
- Deploy in a new conversation rather than at the end of a long authoring session.
- To see what the server sends to the agent, add `"--trace", "CONFIGURATION"`. The server writes the tool list to `parsing.json` under `~/.ibm-odm-management-mcp-server/traces`.

---

## 5. Open a project in Rule Designer

Every project the skill creates or changes opens in ODM Rule Designer:

1. Open ODM Rule Designer
2. Switch to the Rule perspective: `Window > Perspective > Rule > Open`
3. Import the projects: `File > Import > Existing Projects into Workspace`
4. Select both the rule project and the XOM project
5. Lay out the ruleflow: select the `.rfl` file → **Layout all nodes** → **Save**

![Rule Designer](../images/Rule_Designer.png)

---

## Roadmap

**Current**:
- [x] ODM Designer skill (Claude, IBM Bob, other agents) with the `odm` CLI
- [x] Create Decision Services from a specification, and evolve existing rule projects
- [x] Design best-practice review and rule dependency analysis
- [x] Decision Center deployment
- [x] RuleApp deployment to the Rule Execution Server
- [x] ODM Rule Designer Bob mode ([legacy](bob-mode.md))

**Coming Soon**:
- [ ] Additional skills (testing, migration)
- [ ] More sample projects (insurance, logistics, energy)
- [ ] CI/CD pipeline templates
