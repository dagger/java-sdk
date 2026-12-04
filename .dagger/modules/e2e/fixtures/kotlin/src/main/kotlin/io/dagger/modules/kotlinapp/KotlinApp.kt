package io.dagger.modules.kotlinapp

import io.dagger.module.annotation.Enum
import io.dagger.module.annotation.Function
import io.dagger.module.annotation.Object
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** A Kotlin module. */
@Object
class KotlinApp {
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

  /**
   * Repeats a word.
   *
   * @param word the word to repeat
   * @param times how many times to repeat it
   * @param separator what goes between the words
   */
  @Function
  fun repeat(word: String, times: Int = 2, separator: String = " "): String =
    List(times) { word }.joinToString(separator)

  /**
   * Gathers a host's greetings.
   *
   * @param host who hosts
   */
  @Function
  fun party(host: String): Party =
    Party(listOf(greeting(host, Mood.CALM)), greeting(host, Mood.CHEERFUL))

  /**
   * Welcomes a guest, or nobody.
   *
   * @param guest who comes, if anyone
   */
  @Function
  fun welcome(guest: Greeting?): String = guest?.text ?: "nobody"

  /**
   * Starts a counter.
   *
   * @param name what it counts
   */
  @Function
  fun counter(name: String): Counter = Counter(name)

  /**
   * Greets someone after suspending, from another thread.
   *
   * @param name who to greet
   */
  @Function
  suspend fun later(name: String): String = suspendCoroutine { continuation ->
    Thread { continuation.resume("Later, $name!") }.start()
  }

  /** Answers without suspending. */
  @Function
  suspend fun now(): String = "now"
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

/** A host's greeting and the greetings of a party. */
@Object
data class Party(
  /** The greetings. */
  val greetings: List<Greeting>,
  /** The host's greeting. */
  val host: Greeting,
) {
  /** The host's greeting, louder, and the first greeting. */
  @Function
  fun summary(): String = "${host.shout()} ${greetings.first().text}"
}

/** Counts its bumps. */
@Object
data class Counter(
  /** What it counts. */
  val name: String,
) {
  /** How many times bump ran. */
  var count: Int = 0

  /** Counts one more. */
  @Function
  fun bump(): Counter {
    count++
    return this
  }
}

/** How to greet. */
@Enum
enum class Mood {
  CHEERFUL,
  CALM,
}
