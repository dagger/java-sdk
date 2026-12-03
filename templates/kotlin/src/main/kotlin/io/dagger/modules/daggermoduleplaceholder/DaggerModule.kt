package io.dagger.modules.daggermoduleplaceholder

import io.dagger.client.modules.core.Container
import io.dagger.client.modules.core.Core.core
import io.dagger.client.modules.core.Directory
import io.dagger.client.modules.core.Workspace
import io.dagger.module.annotation.Default
import io.dagger.module.annotation.Function
import io.dagger.module.annotation.Object

@Object
class DaggerModule() {
  private lateinit var source: Directory
  private lateinit var baseImageAddress: String

  constructor(ws: Workspace, @Default("alpine:3.24") baseImageAddress: String) : this() {
    this.source = ws.directory("/")
    this.baseImageAddress = baseImageAddress
  }

  /** A container with the workspace source, ready to build. */
  @Function
  fun container(): Container =
    core()
      .container()
      .from(this.baseImageAddress)
      .withDirectory("/src", this.source)
      .withWorkdir("/src")
}
