# Dagger Java SDK

The user experience for authoring Dagger modules in Java, and for calling
modules from Java programs.

A Java module is **self-contained**: the Dagger Java SDK is vendored into it as
buildable source, every file generation writes is committed, and **nothing is
generated when the engine loads the module**. The module builds with a plain
`mvn package`, in an IDE or in CI, without Dagger.

> This repository owns both halves of the Java SDK. The root Dang module
> (`main.dang` / `mod.dang`) owns code generation and scaffolding, and runs when
> the engine asks it to generate a scope. A module runs on a **Dang
> entrypoint** generated into it: the engine reads the module's types from it
> without building the module, and builds the jar only to call a function.

> [!IMPORTANT]
> This SDK needs an engine `v1.0.0-beta.26` or later. On an older engine,
> `dagger module init` and `dagger generate` stop before they write anything,
> with a message that names the floor and the engine's version.
>
> It writes module manifests through
> [`github.com/dagger/sdk-helpers`](https://github.com/dagger/sdk-helpers), the
> manifest builder that
> [dagger/dagger#13992](https://github.com/dagger/dagger/pull/13992) moved out of
> the engine, pinned at its `v1.0.13` tag.

## Install

```sh
dagger module install github.com/dagger/java-sdk
```

The engine recognizes the SDK interface and records the module as the `java` SDK
in `dagger.toml`:

```toml
[modules.java-sdk]
source = "github.com/dagger/java-sdk"

[sdks.java]
module = "java-sdk"
```

## Create a module

```sh
dagger module init java --name my-module --path .dagger/modules/my-module
```

The engine records the module scope in `dagger.toml` and calls this SDK's
`generateScope`, which renders the template, writes `dagger-module.toml`, and
generates the SDK bindings in one step:

```
<module>/
  dagger-module.toml                                            # name and [entrypoint] only
  pom.xml                                                       # two-pass build; dagger.proc defaults to "none"
  src/main/java/io/dagger/modules/<pkg>/<Module>.java
  src/main/java/io/dagger/modules/<pkg>/package-info.java
  src/generated/java/io/dagger/gen/entrypoint/Entrypoint.java   # generated entrypoint
  src/generated/dang/entrypoint/main.dang                       # the module's types and its calls
  src/generated/dang/entrypoint/build.dang                      # the jar's Maven build
  src/generated/dang/entrypoint/dang.toml                       # the Dang and Dagger versions it is written against
  src/generated/sha256sums                                      # every generated file, with its SHA-256
  sdk/src/main/java/...                                         # vendored SDK library
  sdk/src/processor/java/...                                    # vendored annotation processor
  clients/core/src/main/java/...                                # the engine's core API (from the engine schema)
  clients/<name>/src/main/java/...                              # one package per module client
```

The SDK settings become typed flags on `dagger module init java` and are
persisted on the scope:

```sh
dagger module init java --name my-module --template empty
```

`--template` picks a starter under `templates/`: `default` (a small working
module), `empty` (a bare object class), `kotlin` (a module in
[Kotlin](#kotlin)), or `legacy`.

Because everything is committed and the pom defaults `dagger.proc=none`, a
plain `mvn package` runs no annotation processor: it compiles the committed
entrypoint.

## Generate

```sh
dagger generate
```

This regenerates every scope recorded in `dagger.toml`: each module, and each
plain project with clients. The engine narrows the set to the scopes containing
your current directory, so running it inside a module regenerates that module.

Generation runs Maven in containers this SDK controls: it builds the vendored
codegen plugin, generates core from the engine's introspection schema and each
client from its target's schema, vendors the SDK library and annotation
processor as source, and runs the processor once to produce the entrypoint. It
does not delegate code generation back to the engine.

A Java scope is a directory with a `pom.xml`. `findClientRoot` answers with the
nearest one at or above your current directory, which is how
`dagger module client add` and friends find the module or the
[plain project](#clients-in-a-plain-maven-project) you are standing in. A
project built with anything but Maven has no `pom.xml`, so this SDK reports no
scope for it.

## The Dang entrypoint

`dagger generate` writes the module's types into
`src/generated/dang/entrypoint/main.dang`, so `dagger functions` lists them
without a build. A call builds the jar with Maven from the module directory, in
the images `runtime/images` pins, and runs it once per call with the request on
standard input. The dispatch is the switch the annotation processor generates in
`Entrypoint.java`; a failed function's error reaches the caller with its text.

Every module runs on the entrypoint. The `dangEntrypoint` setting has no effect
when `true`, and generation refuses `false`. The `lock` setting has no effect.

A module calls other modules through its [clients](#module-clients). Its
`dagger-module.toml` holds its name and the entrypoint only, so generation
refuses a manifest setting it would drop, such as `include`.

`@Function(cache = ...)` sets a function's cache policy: `"never"`,
`"session"`, or a duration such as `"10m"` after which the result is computed
again.

### Move a module off the runtime

The build/package-only runtime `github.com/dagger/java-sdk/runtime` is removed.
A module whose `dagger-module.toml` names it without a version, or at a branch,
resolves to a commit without the runtime and fails to load. The error says to
set `dangEntrypoint = true` and run `dagger generate`. A module that names it
at a tag or a commit, such as `github.com/dagger/java-sdk/runtime@v1.6.0`,
resolves to that version's runtime, which still loads.

`dagger generate` moves a module to the entrypoint when its runtime source is
`github.com/dagger/java-sdk/runtime`, with or without a version, or the
engine's builtin `java`. Generation refuses any other runtime source, such as a
local path or a fork, with `dagger-module.toml has settings a Dang entrypoint
cannot carry (runtime): remove them`. To move such a module, set its runtime
source to `github.com/dagger/java-sdk/runtime` first.

Generation refuses a dependency that no client covers, so add the clients
first.

1. Run `dagger module client add <module-ref>` for each `[[dependencies]]`
   entry of the module.
2. In a workspace that pins an older release of this SDK, set
   `dangEntrypoint = true` on the module's scope in `dagger.toml`. An older
   release keeps a module on the runtime unless the setting is `true`. The
   current release moves the module with the setting unset, and refuses only
   `false`:

   ```toml
   [sdks.java.scopes."path/to/module".settings]
   dangEntrypoint = true
   ```

3. Run `dagger generate`.
4. Commit the files `dagger generate` writes.

### The engine release a module targets

A module on the entrypoint targets `v1.0.0-beta.31`: its bindings use the
running engine's view of that release, its entrypoint sets
`DAGGER_CLIENT_VERSION` on the process that runs a call, and generation writes
`src/generated/dang/entrypoint/dang.toml` with `dang = "2.1"` and that release
on the `Dagger` import. Generation keeps other files and settings there, drops
comments, and refuses settings it would break. Those files are listed in
`src/generated/sha256sums`, so after editing one, run `dagger generate`. The
`targetVersion` scope setting accepts only that release.

Generated Java names follow Java's conventions as the engine formats them:
`Json`, `Id` and `Llm` for `JSON`, `ID` and `LLM`, `asJson()` for `asJSON`, and
`PER_SESSION` for `PerSession`. A method or enum constant the engine renames
keeps its schema name as a deprecated alias; a renamed class has no alias.

### Stale generated files

A call refuses a module on the entrypoint whose generated files are stale, and
names the files. Before it runs the jar, `build.dang` checks two things:

- Every file in `src/generated/sha256sums` still has the SHA-256 that
  generation recorded. A generated file edited or removed by hand fails the
  call.
- The entrypoint the annotation processor generates from the module's code at
  call time is the committed one. The build packages that fresh entrypoint and
  compares it with `Entrypoint.java` and `main.dang`. A function added,
  removed or changed without `dagger generate` fails the call.

A change to a function's body alone generates the same entrypoint, so the call
runs the new code. `dagger generate` writes the stale files again. With
`vendorSdkJar`, the build compiles against the vendored jar, which has no
annotation processor, so only the first check applies. `dagger functions` reads
the committed `main.dang` and checks nothing.

## The core API

The engine's own API is a client package, `io.dagger.client.modules.core`,
generated under `clients/core`. Module code enters it through `core()`, a
static method of its root class `Core`:

```java
import static io.dagger.client.modules.core.Core.core;

import io.dagger.client.modules.core.Container;

Container base = core().container().from("alpine:3.22"); // the session Dagger.dag() holds
Container same = core(session).container().from("alpine:3.22"); // an io.dagger.client.Session
```

`Dagger.dag()` returns that `io.dagger.client.Session`, which has no API of
its own. The hand-written runtime stays in `io.dagger.client`: `Dagger`,
`Session` and the exceptions under `io.dagger.client.exception`.
`io.dagger.client.Version`, the engine version the SDK was generated for, is
generated into the vendored SDK, not into core.

### Upgrade a module written against `dag()`

This SDK keeps no compatibility layer. Module code that calls
`dag().container()` or imports a core type from `io.dagger.client` no longer
compiles. `dagger generate` refuses a `pom.xml` that still compiles
`sdk/src/generated/java`, where core was generated before, and then fails with
the compiler's error:

```
cannot find symbol
  symbol:   method container()
  location: class io.dagger.client.Session
```

To upgrade the module:

1. In `pom.xml`, replace `<source>sdk/src/generated/java</source>` with
   `<source>clients/core/src/main/java</source>`.
2. Replace `import static io.dagger.client.Dagger.dag;` with
   `import static io.dagger.client.modules.core.Core.core;`.
3. Replace each `dag().` call with `core().`.
4. Replace each import of a core type, such as `io.dagger.client.Container`,
   with the same class in `io.dagger.client.modules.core`.
5. Replace each use of the class `Client` with `Core`, such as
   `Client.ClientDepArguments` with `Core.ClientDepArguments`.
6. Run `dagger generate`.

## Module clients

A module calls other modules through generated clients:

```sh
dagger module client add <module-ref>
```

On the Dang entrypoint, each client is a package of its own,
`io.dagger.client.modules.<pkg>`, generated under `clients/<name>`. `<pkg>` is
the module name in lowercase, with only its letters and digits. Module code
enters a client by static import, as it enters core:

```java
import static io.dagger.client.modules.clientdep.ClientDep.clientDep;

String greeting = clientDep().greeting();
```

A client loads its target with `serveModule` when the module first calls it. A
local target is named by its path from the workspace root, and the engine
resolves that path in the calling module's own tree. A git target is loaded at
the commit its ref resolved to when the client was generated, even after a newer
tag matches the ref; `dagger generate` moves the client to the newer commit.

A client types each check of its target as the core object `Check`, whatever
type the check's author wrote and whatever engine version the target declares.
Reading `pass()` or `error()` runs the check. `error()` is empty when the check
passes:

```java
import io.dagger.client.modules.core.Check;

Check test = clientDep().test();
boolean passed = test.pass();
String failure = passed ? "" : test.error().orElseThrow().message();
```

The module's `dagger-module.toml` lists no dependencies. Generation adds a
`dagger-clients` profile to `pom.xml`, which compiles each client's package. It
rewrites the profile on every generation and removes it with the last client, so
do not edit it.

A module that moves to the entrypoint keeps its `[[dependencies]]` as clients:
generation drops each dependency that a client of the scope covers, and refuses
a dependency that no client covers, by name. Add a client for it, or remove it
from the manifest.

### A client to the module itself

A module calls one of its own functions through the engine with a client to
itself. Add it from the module's directory:

```sh
dagger module client add .
```

The client is a package like any other, and its target is the module's own
path:

```java
import static io.dagger.client.modules.mymodule.MyModule.myModule;

String greeting = myModule().greeting("self");
```

Generation reads the client's schema from the module's committed entrypoint,
which the same generation then rewrites. A function therefore reaches the
client one `dagger generate` after the one that adds it to the module. Until
then, module code that calls it through the client does not compile, and
generation fails. Add the function and run `dagger generate` twice before you
call it through the client.

## Clients in a plain Maven project

A plain Maven project, a `pom.xml` with no `dagger-module.toml`, calls modules
through clients too. Add a client from inside the project:

```sh
dagger module client add <module-ref> --sdk java
```

Generation writes the tree a module gets, without the module's own files:

```
<project>/
  pom.xml                            # gains the dagger-sdk and dagger-clients profiles
  sdk/src/main/java/...              # vendored SDK library
  sdk/src/processor/java/...         # vendored annotation processor, not compiled here
  clients/core/src/main/java/...     # the engine's core API, as a client sees it
  clients/<name>/src/main/java/...   # one package per client
```

The `dagger-sdk` profile compiles `sdk/` and `clients/core` and adds the
dependencies they need. The `dagger-clients` profile compiles each client's
package, as in a module. Generation rewrites both profiles every time, so do not
edit them. The SDK sources need Java 17 or later.

A client package is the same in a project as in a module. Core is not: a
project gets the engine's client API, which has `host()` and the engine's own
types that a module's core hides.

A program calls a client with no connection code:

```java
import static io.dagger.client.modules.clientdep.ClientDep.clientDep;

public class App {
  public static void main(String[] args) throws Exception {
    System.out.println(clientDep().greeting());
  }
}
```

The first call starts `dagger session` in the program's working directory, with
the CLI that `_EXPERIMENTAL_DAGGER_CLI_BIN` names or the `dagger` on the `PATH`.
The session stops before the program exits. A local target is named by its path
from the workspace root, so run the program inside the workspace. A program that
Dagger starts uses the session in its environment instead.

The project builds with `mvn package` and no engine. Its `pom.xml` decides how
to package the program. The SDK logs through SLF4J and adds no backend for it:
add one, such as `slf4j-simple`, to see the session's progress.

## Kotlin

```sh
dagger module init java --name my-module --template kotlin
```

The `kotlin` template writes the `default` template's module in Kotlin, built
by Maven. kapt, the Kotlin compiler's annotation processing, runs this SDK's
processor on Java stubs of the Kotlin sources. The pom jars the vendored
processor and installs it into the local Maven repository, because kapt loads
a processor only from a jar. Kotlin has no package annotations: to describe the
module, add `src/main/java/.../package-info.java` with
`@Module(description = "...")`.

The processor reads Kotlin through kapt's stubs:

- KDoc on a class, function, parameter, property or enum class is its
  description. kapt drops the KDoc of an enum entry.
- A nullable parameter, such as `nickname: String?`, is an optional argument,
  and the function gets `null` when the caller omits it. In Java, a parameter
  with an annotation named `Nullable`, on its declaration or on its type such as
  JSpecify's, is optional too.
- A property with a public getter and a backing field is a schema field of its
  object, and takes the backing field's value. A property is public by default,
  so make a helper property `private` or `@Transient` to keep it out of the
  schema. A computed `val`, with a getter and no backing field, is not a schema
  field.
- To call a function on an object, the entrypoint rebuilds the object with the
  public constructor that has the most parameters, all named after properties,
  such as a data class's primary constructor. It rebuilds such an object the
  same way when a function takes it as an argument, alone or in a list, and
  when it is a property of another rebuilt object. A public `var` declared in
  the class body gets its value back through its setter.
- A `suspend` function runs with an empty coroutine context, so with no `Job`
  and no dispatcher of its own, and the call waits for its result.
- A function parameter with a default value, such as `times: Int = 2`, is an
  optional argument, and Kotlin computes the default when the caller omits it
  or passes an explicit null. `@Default` on the parameter wins. kapt drops the
  default from its stubs, so the processor reads which parameters have one
  from the class's Kotlin metadata, with `kotlin-metadata-jvm`, which the
  template's kapt configuration adds.

Kotlin features the SDK does not support:

- The value of a function parameter's default: the schema shows none, because
  only Kotlin's compiled code knows it. Declare it with `@Default` to show it.
- A default value of a constructor parameter: kapt drops it, so the argument
  is required. Declare the default with `@Default` too.
- A function with default values and more than 32 parameters: generation fails
  and names the function.
- A data class as a property of an object that the entrypoint does not
  rebuild, such as the module's main object: JSON-B reads that main object
  without its constructor, and the data class with it. A data class without a
  no-argument constructor fails the call; one with a no-argument constructor
  loses the values of its `val` properties. Reading the nested schema field
  itself works.
- State in a `var` declared in the class body of an object rebuilt through its
  constructor, when the `var` is private or has a private setter: the `var`
  starts from its initial value on each call.
- Gradle: the template builds with Maven only.

The template targets the latest Kotlin release when this SDK is released: its
`pom.xml` names the version in `kotlin.version`.

## Libraries on Maven Central

A Dagger engine release publishes three libraries, built by `libraries.dist` of
this module, at the release's version without the `v`:

- `io.dagger:dagger-java-sdk`, the SDK library: `io.dagger.client`, its
  exceptions and the module annotations.
- `io.dagger:dagger-clients-core`, the core API of that release, which requires
  `dagger-java-sdk` at exactly the same version.
- `io.dagger:dagger-java-annotation-processor`, the annotation processor that
  generates a module's entrypoints, which requires `dagger-clients-core` at
  exactly the same version. Only a Dagger module's build needs it, and nothing
  consumes it yet.

A program that calls only the core API depends on `dagger-clients-core`:

```xml
<dependency>
    <groupId>io.dagger</groupId>
    <artifactId>dagger-clients-core</artifactId>
    <version>1.0.0-beta.32</version>
</dependency>
```

A module, and a project with clients, keep the vendored SDK.

## Collections

`@Collection` marks an object whose items the engine serves by key, as `keys`,
`get`, `list` and `subset`. `@Keys` marks its keys field, `@Get` its
get function, and `@Delta` a `CollectionDelta` field that receives the keys
added and removed since the module returned it. A function that returns its
receiver keeps the collection's base; a new instance starts its own.
[docs/collections.md](docs/collections.md) describes them.

## Pre-1.0 modules

A module configured by `dagger.json` moves to the entrypoint the first time it
is generated when its `sdk` is the engine's builtin `java` or
`github.com/dagger/java-sdk/runtime`, with or without a version. A
`dagger-module.toml` that names the entrypoint replaces the `dagger.json`, so
the two cannot disagree. Generation refuses any other `sdk`, as it refuses any
other runtime source of a [module on the
runtime](#move-a-module-off-the-runtime), and a dependency of the `dagger.json`
that no client covers. Generation also refuses a `dagger.json` with a field
besides `$schema`, `name`, `engineVersion`, `sdk` and `dependencies`, such as
`source`, `include` or `exclude`: remove those fields first.

## Test

```sh
dagger check
```

On the engine the CLI runs on, this runs the SDK library's unit tests
(`packager:unit-tests`), the staleness checks of the prebuilt assets and the
templates, and the e2e checks of `.dagger/modules/e2e`. They are not run on an
engine at the floor, `v1.0.0-beta.26`.

The e2e checks drive the CLI of the engine that runs them. Most CLI calls share
the check's session. `entrypoint:cache-policy-sessions-check`,
`clients:pinned-git-client-check` and `standalone:standalone-client-check` give
each call a session of its own. `dev-sdk-check` installs this checkout as the
`java` SDK, initializes a Java module through the CLI, and calls it.
