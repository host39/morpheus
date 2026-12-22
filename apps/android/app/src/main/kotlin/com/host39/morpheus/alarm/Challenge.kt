package com.host39.morpheus.alarm

import kotlin.random.Random

data class Problem(val text: String, val answer: Int)

const val PROBLEM_COUNT = 3

/** Problems to solve before the alarm stops. The same [seed] gives the same problems. */
fun createProblems(difficulty: Difficulty, seed: Int): List<Problem> {
    val random = Random(seed)
    return List(PROBLEM_COUNT) {
        when (difficulty) {
            Difficulty.EASY -> {
                val first = random.nextInt(12, 50)
                val second = random.nextInt(11, 40)
                Problem("$first + $second", first + second)
            }
            Difficulty.MEDIUM -> {
                val first = random.nextInt(12, 30)
                val second = random.nextInt(3, 9)
                val third = random.nextInt(11, 40)
                Problem("$first × $second + $third", first * second + third)
            }
            Difficulty.HARD -> {
                val first = random.nextInt(13, 30)
                val second = random.nextInt(12, 20)
                val third = random.nextInt(11, 60)
                Problem("$first × $second − $third", first * second - third)
            }
        }
    }
}
