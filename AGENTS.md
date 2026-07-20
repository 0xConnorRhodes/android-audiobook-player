# AGENTS.md

## Scope

- This file is the root agent contract for the whole repository. `CLAUDE.md` is a symlink to it; keep `AGENTS.md` canonical.
- Keep it short, current, and repo-specific. Do not add task-only prompts, secrets, generic Kotlin/Android advice, or rules already enforced
  by ktlint/lint.
- If a rule only applies under one subtree, prefer a nested `AGENTS.md` there instead of growing this file.

## Source Of Truth

- Architecture and module boundaries: `docs/architecture.md`. Read it before changing dependencies, DI wiring, navigation, playback,
  scanning, data, or module structure.
- Module inventory: `settings.gradle.kts`.
- Dependency versions and plugin aliases: `gradle/libs.versions.toml`.
- Build conventions: `plugins/src/main/kotlin`.

## Commands

- Assemble the free debug app: `./gradlew :app:assembleFreeDebug`.
- Run all unit tests: `./gradlew voiceUnitTest`.
- Run unit tests for a library module: `./gradlew :<moduleName>:testDebugUnitTest`.
- Run app unit tests: `./gradlew :app:testFreeDebugUnitTest`.
- Create and register a new module: `./scripts/new_module.main.kts :features:<name>`.
- Discover available Gradle tasks with `./gradlew tasks --all` when unsure.

### Building on the server

This is an AGP 9.x app — it needs **JDK 21**, not the JDK 17 default. Build
inside the shared shell (`shell.nix`, which provides
`temurin-bin-21`) with JAVA_HOME pointed at 21:

```sh
cd audiobook_player
nix-shell ../shell.nix --run 'env JAVA_HOME=$(dirname $(dirname $(readlink -f $(which java)))) ./gradlew :app:assembleFreeDebug --no-daemon -Dorg.gradle.workers.max=1'
```

(or set `org.gradle.java.home` to the temurin-21 nix store path in
`gradle.properties`). `gradle.properties` is gitignored (holds
`voice.versionCode`/`versionName` + heap/isolated-projects settings) —
recreate it if absent; the build falls back to `versionCode=Int.MAX_VALUE`
otherwise.

**OOM risk.** This 40+ module fork is the known-OOM case on the 8 GB box
(see `learnings/oom-kill-on-release-build.md`): the kernel OOM-kills the
gradle daemon when swap fills, not a JVM heap error. Always build with
`--no-daemon`, `workers.max=1`, and the heap capped at 2g, and free other
memory first. Prefer `the release script audiobook_player` (it caps
the heap on the server automatically).

## Architecture Rules

- Put user-facing screens and flows in `:features:*`.
- Put reusable services, data contracts, playback, scanning, logging, strings, and shared UI in `:core:*`.
- Keep `:app` and `:navigation` focused on app wiring and navigation integration.
- Do not introduce feature-to-feature dependencies. Feature modules should depend on core modules and infrastructure abstractions.
- Core modules must not depend on feature modules.
- Define project dependencies in Gradle files using version catalog entries; do not hardcode dependency versions outside
  `gradle/libs.versions.toml`.

## Implementation Rules

- Make the smallest change that satisfies the request and fits the existing module boundary.
- Prefer existing project patterns, fakes, stores, dispatchers, DI modules, and UI components over new abstractions.
- Keep functions small and names clear. Avoid comments unless they explain a non-obvious reason, workaround, or side effect.
- Formatting is handled by the git hook. Ignore formatting.
- Do not touch signing, release, Fastlane, CI, dependency upgrades, or large generated assets unless the task requires it.

## Testing

- Add or update focused tests for changed behavior, especially domain logic, state reducers/view models, persistence, navigation, and bug
  fixes.
- Prefer lightweight in-memory fakes such as `MemoryFeatureFlag` and `MemoryDataStore` when available.
- For Compose view state tests, use Molecule plus Turbine:

  ```kotlin
  backgroundScope.launchMolecule(RecompositionMode.Immediate) {
    viewModel.viewState()
  }.test {
    awaitItem()
  }
  ```

- Run the narrowest meaningful test first. Broaden to `./gradlew voiceUnitTest` when touching shared behavior, cross-module contracts, or
  risky refactors.
- If tests cannot be run, state the concrete reason and the command that should be run.

## Done Criteria

- Relevant tests or build checks have passed, or the reason they were not run is explicit.
- The diff is scoped to the requested behavior and does not rewrite unrelated code.
- New public behavior is covered by tests or clearly justified if not.
- Instructions in this file stay accurate. Fix stale commands or misleading guidance when found.
