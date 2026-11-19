# cozy-launcher

Launcher for the Cozy CLI.

The `cozy` Coursier app entry points at this launcher. The launcher resolves a
selected Cozy runtime artifact, then invokes `cozy.Cozy` in the same JVM.
Normal Cozy CLI arguments are passed through:

```bash
cozy modeler-scala src/main/cozy/model.cml --save target/cozy
cozy sbt-bridge v1 --request /tmp/request.json
```

## Runtime

```bash
cozy runtime current
cozy runtime use recommended
cozy runtime use latest-snapshot
cozy runtime install 0.2.20-SNAPSHOT
cozy runtime cache status
cozy runtime catalog show
```

Version selectors:

- `recommended`: operator-selected default runtime from the catalog.
- `latest` / `latest-stable`: newest stable runtime in the catalog.
- `latest-snapshot`: newest snapshot runtime in the catalog.
- `newest`: newest enabled runtime across all catalog channels.

Use `--runtime <version>` to override the selected runtime for one invocation:

```bash
cozy --runtime 0.2.20-SNAPSHOT sbt-bridge v1 --request /tmp/request.json
```

For a CAR/SAR build without an explicit Cozy version, select by its exact CNCF
compile version:

```bash
cozy --cozy-for-cncf 0.5.2 sbt-bridge v1 --request /tmp/request.json
```

The catalog lists only evidence-proven compatible Cozy versions for this
selector. The numerically newest active version wins; global `latest` is not
used as a compatibility guess. A missing mapping fails closed. This launcher
selector is distinct from the Cozy generator's `--cncf-version` argument.

Use a local Cozy checkout while developing Cozy itself:

```bash
cozy --runtime-dev-dir /path/to/cozy sbt-bridge v1 --request /tmp/request.json
```

`--runtime-dev-dir` bypasses Coursier runtime resolution, resolves the selected
checkout's `Runtime / fullClasspath`, and invokes `cozy.Cozy` through java direct
execution. Prepare the initial classpath with the `cozyExportRuntimeClasspath`
SBT task in the selected Cozy checkout. Use the same task for initial preparation
of a development cozy-launcher checkout when `development.launcher.dev-dir` is
enabled. The launcher stops with
an error if `target/cozy.d/runtime-classpath.txt` is missing, empty, malformed, or refers to an unavailable entry; it never
starts SBT to regenerate the file. This file is a list of classpath locations,
not a compilation freshness receipt. The launcher does not scan build or source
files or compare their modification times with the classpath file.

After source changes, use SBT incremental compilation to update the classes at
the same locations, then reuse the classpath without `publishLocal` or export.
Adding or deleting class files within a referenced classes directory, or
replacing a JAR at the same path, does not require a new classpath. Re-export
when the required classpath entries change (for example, a dependency is added,
removed or moved, or the classes output directory changes). A `build.sbt` edit
alone does not establish such a change. Compilation and dependency resolution
belong to SBT; the launcher invokes the supplied classpath and reports actual
loading or invocation failures without inferring freshness from timestamps.

The preparation task also writes `target/cozy.d/runtime-version.txt`, which
binds an explicitly requested SNAPSHOT version to the selected checkout.

For a project declaring its Cozy build runtime, `project.yaml` is authoritative:

```yaml
build:
  cozyVersion: "0.3.1"
```

The nearest `project.yaml` from the working directory through the launcher
workspace boundary selects that runtime version. It overrides generic launcher
`runtime.version` while retaining a configured development checkout as a
candidate. A matching SNAPSHOT checkout runs directly; a mismatched checkout or
a release version uses the declared artifact. It does not create or require a
local `.cozy/launcher.yaml`.

Execution selection precedence is:

1. `--runtime-dev-dir` at invocation time.
2. `--runtime` at invocation time. A configured development checkout is used
   when it declares the same SNAPSHOT version; otherwise the requested artifact
   is resolved.
3. `--cozy-for-cncf` at invocation time selects the newest proven compatible
   version. `sbt-cozy` passes `--runtime` instead when the project or build
   declares an exact Cozy version.
4. A declared concrete version, including `project.yaml build.cozyVersion`,
   uses an exactly matching SNAPSHOT checkout or its requested artifact.
5. Without a concrete version, configured checkout selectors:
   `COZY_RUNTIME_DEV_DIR`, direct `runtime.dev-dir`, and the switchable
   `development.runtime.dev-dir` candidate.
6. Otherwise, the `RuntimeVersionStore`-selected version. Its inputs retain their internal
   precedence: explicit `COZY_RUNTIME_VERSION` or `COZY_VERSION`, the project's
   `build.cozyVersion`, then ordinary launcher configuration and legacy version
   selection.

Configured checkout selectors can satisfy an explicit `--runtime` only through
an exact SNAPSHOT version match. A mismatch cannot shadow the requested
runtime. When both CLI selectors are supplied, `--runtime-dev-dir` wins.

## Configuration

Before the command name, `--config <file>` (or `--config=<file>`) selects
launcher configuration. It can follow leading runtime selectors such as
`--runtime <version>` or `--runtime-dev-dir <dir>`. After the command name,
`--config` belongs to the Cozy command and is forwarded unchanged to the runtime.
Use `--launcher-config <file>` (or `--launcher-config=<file>`) to select
launcher configuration explicitly at any position before `--`.

For example, this invocation uses separate launcher and component-init
configuration files:

```bash
cozy --config etc/launcher.yaml init component --config etc/cozy-init.yaml --save ./my-component
```

The equivalent explicit launcher option can also follow the command:

```bash
cozy init component --launcher-config etc/launcher.yaml --config etc/cozy-init.yaml --save ./my-component
```

The `--` delimiter and all following arguments are passed through unchanged,
including configuration options.

Launcher configuration is read from:

```text
~/.cozy/launcher.yaml
ancestor conf/cozy/launcher.yaml and .cozy/launcher.yaml files, outermost first
$PWD/conf/cozy/launcher.yaml
$PWD/.cozy/launcher.yaml
```

Ancestor discovery lets a workspace such as `cncf-samples` or sbt scripted
tests keep one root `.cozy/launcher.yaml` for nested sample and fixture
directories. A nested directory can still override the inherited settings with
its own `conf/cozy/launcher.yaml` or `.cozy/launcher.yaml`.

Relative `launcher.dev-dir`, `runtime.dev-dir`,
`development.launcher.dev-dir`, and `development.runtime.dev-dir` values in a
`launcher.yaml` are resolved from the directory that contains that particular
configuration file. This keeps an inherited workspace declaration stable when
the command is invoked from a nested package directory. Absolute declaration
paths remain unchanged. In contrast, the explicit invocation selectors
`--runtime-dev-dir`, `COZY_RUNTIME_DEV_DIR`, and `COZY_LAUNCHER_DEV_DIR` retain
their invocation-CWD-relative behavior.

`conf/cozy/launcher.yaml` is shared launcher configuration when it is intentionally public.
`.cozy/launcher.yaml` is a local sensitive launcher/runtime override and should normally be git-ignored.
Normal Cozy/BoK operation settings belong in `conf/cozy/config.yaml`; local sensitive operation overrides belong in `.cozy/config.yaml`.

Example:

```yaml
development:
  enabled: true
  launcher:
    dev-dir: /Users/asami/src/dev2026/cozy-launcher
  runtime:
    dev-dir: /Users/asami/src/dev2025/cozy

runtime:
  version: recommended
  catalog:
    url: https://www.simplemodeling.org/repository/cozy/runtime-catalog.yaml

repositories:
  coursier:
    - ivy2Local
    - central
  maven:
    - https://www.simplemodeling.org/repository/maven
```

`development.enabled` is the single switch for the launcher and runtime
development checkouts in this file. Set it to `false` to retain the configured
candidate paths while using the installed launcher and selected published
runtime. No shell environment switch is required. Higher-precedence project
launcher configuration may override the global switch.

The launcher and runtime sections can override the common switch independently.
For example, this uses the development Cozy launcher with the published Cozy
runtime while retaining both checkout paths:

```yaml
development:
  enabled: false
  launcher:
    enabled: true
    dev-dir: /Users/asami/src/dev2026/cozy-launcher
  runtime:
    enabled: false
    dev-dir: /Users/asami/src/dev2025/cozy
```

Section `enabled` values take precedence over `development.enabled`.

Direct `launcher.dev-dir` controls launcher delegation. For runtime execution,
the CLI selectors are ordered as described above; when neither is supplied,
`COZY_RUNTIME_DEV_DIR`, direct `runtime.dev-dir`, and the switchable
`development.runtime.dev-dir` candidate control checkout selection. In normal
operation, `launcher.yaml` is the single place that controls development
selection; CLI and environment overrides are reserved for explicit emergency
control. Use `development.*` for paths controlled by the file switch.

When an effective launcher or runtime development switch is `true`, its
corresponding `dev-dir` is required. A direct environment directory also
satisfies this configuration-time requirement; CLI options may override a valid
selection according to the execution precedence when the command is processed.
Missing directories fail during launcher configuration instead of silently
selecting a published implementation.

`.cozy/config.yaml` remains Cozy build/publish configuration and is not read as
launcher configuration.

## Coursier Channel

Install the app from the channel:

```bash
cs install cozy --channel https://www.simplemodeling.org/repository/cozy/coursier-channel.json
```

Publication is intentionally constrained by version type:

```bash
# Public release versions are published to the repository.
sbt publish

# Development SNAPSHOT versions are local-only.
sbt publishLocal
```

`publishLocal` is refused for release versions. `publish` is refused for
SNAPSHOT versions.

`publish` also updates:

```text
repository/cozy/coursier-channel.json
```

with the `cozy` app entry:

```json
{
  "cozy": {
    "repositories": [
      "central",
      "https://www.simplemodeling.org/repository/maven"
    ],
    "dependencies": [
      "org.simplemodeling:cozy-launcher_3:<version>"
    ],
    "mainClass": "cozy.launcher.CozyLauncherMain"
  }
}
```
