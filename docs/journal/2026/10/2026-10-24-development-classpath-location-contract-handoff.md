# Development classpath locations: removal of the mtime gate

## Decision and cause

The development classpath is a list of locations, not a compilation freshness
receipt. Its purpose is to run compiled classes directly from a checkout without
paying the cost of `publishLocal` after ordinary source changes.

Phase 5.1 validation in textus-control-center stopped with `development classpath
stale`. The launcher rejected `target/cozy.d/runtime-classpath.txt` when any
`build.sbt`, `project/**` or `src/main/**` input had an equal or newer modification
time. This did not establish that the classpath locations had changed or that
the compiled classes were obsolete. Inspection found 480 existing entries in
the selected Cozy checkout, including `target/scala-2.12/classes`. Existence
alone does not prove dependency correctness or successful compilation either.

## Implemented contract

- Remove the mtime comparison and the source/build directory scan entirely.
- Retain the missing/empty classpath diagnostic and explicit preparation task.
- Reuse the prepared list after incremental compilation updates class files at
  the same locations. Adding/removing classes inside a referenced directory or
  replacing a JAR at its existing path does not require exporting the list.
- Re-export when required entries change: dependencies added/removed/moved or
  output directories changed. Editing `build.sbt` alone is not such evidence.
- Let SBT own compilation/dependency resolution. The launcher does not start
  SBT, infer freshness, touch the list, or introduce a replacement hash/receipt
  gate. Actual loading/invocation failures retain their normal error behavior.

The public contract is in [README](../../../../README.md). Implementation is in
`src/main/scala/cozy/launcher/CozyRuntimeResolver.scala`; regression coverage is
in `src/test/scala/cozy/launcher/CozyLauncherSpec.scala`. The shared
`DevelopmentClasspath` implementation serves both development runtime selection
and development launcher delegation.

## Validation

Selected command: `testOnly cozy.launcher.CozyLauncherSpec`, including the normal
test-compilation dependency. Regression scenarios cover missing/empty input,
equal/newer build/project/source/resource mtimes, class updates/additions/removal,
in-place JAR replacement, preservation of classpath bytes/mtime and subsequent
explicit replacement of the location list.

Execution used the registered `cncf_command_runner` (GPT-6 Luna, medium).
The final run passed **30 tests, 0 failures or aborted suites**, with SBT and
wrapper exit 0 and `process=terminated serialization=sbt-native`.
This is standalone producer validation, not Phase 5.1 acceptance.

The first run compiled successfully and passed the new classpath scenario but
had 29 successes and one existing runtime-selection fixture failure: the
explicit checkout lacked `build.sbt`. The fixture now declares the requested
`0.3.2-SNAPSHOT` version; runtime-selection product behavior was not changed.
The original failed run is retained separately from the successful rerun.

Local evidence:

- Initial log:
  `/private/tmp/skill.cncf.d/a-0ae0774b-900e-4cf0-85e7-b0deb4fadf3d/71036-20261024T070808Z.log`
- Final log:
  `/private/tmp/skill.cncf.d/a-9346d493-6d12-4ac3-959f-fada93d4cfb1/73468-20261024T070957Z.log`
- Final summary:
  `/private/tmp/skill.cncf.d/a-9346d493-6d12-4ac3-959f-fada93d4cfb1/73468-20261024T070957Z.summary.json`

`git diff --check` also passed. The revised source is compiled in this checkout;
no installed launcher has been replaced by this chat.

## Handoff to textus-control-center development

1. Preserve the existing Phase 5.1 Session
   `fd87cec948d0933cb6181af1f696cb52`, issued work, accepted Submit, history,
   repair counts, prior validation evidence and any in-flight restoration.
   Read the current revision from the workflow; this document does not freeze or
   override it. Do not restart the Phase or reset/refund counters.
2. Treat the prior stale-classpath error as an actual launcher rejection with
   an incorrect freshness premise. Do not erase it or reinterpret it as a
   passed compilation/test run. A successful export is a workaround outcome,
   not evidence that the faulty gate was fixed.
3. Adopt the qualified launcher implementation through the existing runtime
   selection/preparation path. Check which launcher the CLI actually loads:
   editing this source checkout does not update an already installed launcher.
   Do not repeatedly export or touch Cozy's classpath merely to satisfy mtimes.
   Compile Cozy when its source changes; export only for changed locations.
4. Continue the same issued work through normal sm-workflow Submit/Advance
   semantics. Do not replay a previously accepted Submit. Phase validation
   remains runtime-owned; these launcher tests do not replace it.
5. Preserve completed checks whose scope remains applicable. Record actual
   resumed validation independently; a launcher fix alone does not mean
   Phase 5.1 has passed.

The user explicitly authorized the launcher fix and this coordination. No
consumer Session, configuration, test selection or historical evidence was
edited by the architecture chat. No commit, remote publication or push is
included in this change.
