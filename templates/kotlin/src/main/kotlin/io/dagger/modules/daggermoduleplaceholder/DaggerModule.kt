package io.dagger.modules.daggermoduleplaceholder

import io.dagger.module.annotation.Enum
import io.dagger.module.annotation.Function
import io.dagger.module.annotation.Object

/** A Kotlin module. */
@Object
class DaggerModule {
  /**
   * Greets someone.
   *
   * @param name who to greet
   * @param nickname what to call them instead, if anything
   */
  @Function
  fun hello(name: String, nickname: String?): String = "Hello, ${nickname ?: name}!"

  /**
   * Builds a greeting.
   *
   * @param name who to greet
   * @param mood how to greet them
   */
  @Function
  fun greeting(name: String, mood: Mood): Greeting =
    Greeting(if (mood == Mood.CHEERFUL) "Hello, $name!" else "Hi, $name.", mood)
}

/** A greeting and its mood. */
@Object
data class Greeting(
  /** The greeting. */
  val text: String,
  /** How it greets. */
  val mood: Mood,
) {
  /** The greeting, louder. */
  @Function
  fun shout(): String = text.uppercase()
}

/** How to greet. */
@Enum
enum class Mood {
  CHEERFUL,
  CALM,
}
