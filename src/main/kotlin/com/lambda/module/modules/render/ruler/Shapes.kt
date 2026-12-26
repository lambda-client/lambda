package com.lambda.module.modules.render.ruler

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class Cell(val x: Int, val y: Int, val z: Int) {
    fun offset(dx: Int, dy: Int, dz: Int) = Cell(x + dx, y + dy, z + dz)
}

object Shapes {
    fun line(start: Cell, end: Cell): List<Cell> {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dz = end.z - start.z
        val steps = max(abs(dx), max(abs(dy), abs(dz)))

        if (steps == 0) return listOf(start)

        return (0..steps).map { step ->
            val progress = step.toDouble() / steps
            start.offset((dx * progress).roundToInt(), (dy * progress).roundToInt(), (dz * progress).roundToInt())
        }
    }

    fun boxSize(a: Cell, b: Cell) = Cell(abs(a.x - b.x) + 1, abs(a.y - b.y) + 1, abs(a.z - b.z) + 1)

    fun boxVolume(a: Cell, b: Cell): Long = boxSize(a, b).let { it.x.toLong() * it.y * it.z }

    fun boxShellCount(a: Cell, b: Cell): Long {
        val size = boxSize(a, b)
        val inner = max(size.x - 2, 0).toLong() * max(size.y - 2, 0) * max(size.z - 2, 0)
        return boxVolume(a, b) - inner
    }

    fun boxShell(a: Cell, b: Cell): List<Cell> {
        val minX = min(a.x, b.x); val maxX = max(a.x, b.x)
        val minY = min(a.y, b.y); val maxY = max(a.y, b.y)
        val minZ = min(a.z, b.z); val maxZ = max(a.z, b.z)

        val cells = ArrayList<Cell>()
        for (x in minX..maxX) for (y in minY..maxY) for (z in minZ..maxZ) {
            val outside = x == minX || x == maxX || y == minY || y == maxY || z == minZ || z == maxZ
            if (outside) cells.add(Cell(x, y, z))
        }
        return cells
    }

    fun circleMinOffset(diameter: Int) = -((diameter - 1) / 2)

    fun circle(diameter: Int): List<Pair<Int, Int>> {
        require(diameter >= 1) { "diameter must be at least 1" }

        val radius = diameter / 2.0
        val minOffset = circleMinOffset(diameter)

        // Distance of a block's middle from the middle of the circle
        fun distance(index: Int) = index + 0.5 - radius

        fun filled(i: Int, j: Int): Boolean {
            if (i !in 0 until diameter || j !in 0 until diameter) return false
            val x = distance(i)
            val z = distance(j)
            return x * x + z * z <= radius * radius
        }

        val offsets = ArrayList<Pair<Int, Int>>()
        for (i in 0 until diameter) for (j in 0 until diameter) {
            if (!filled(i, j)) continue

            // A block belongs to the outline when one of its two neighbors pointing away from the middle is empty
            val outwardI = if (distance(i) >= 0) i + 1 else i - 1
            val outwardJ = if (distance(j) >= 0) j + 1 else j - 1

            if (!filled(outwardI, j) || !filled(i, outwardJ)) offsets.add(Pair(i + minOffset, j + minOffset))
        }
        return offsets
    }

    fun archDefaultHeight(width: Int) = (width + 1) / 2

    fun arch(width: Int, height: Int, pointed: Boolean = false): List<Pair<Int, Int>> {
        require(width >= 1) { "width must be at least 1" }
        require(height >= 1) { "height must be at least 1" }

        val halfWidth = (width - 1) / 2.0
        val top = height - 1.0

        // Follows the left half of the curve in small steps and collects the blocks it passes through.
        // The right half is its mirror image, which keeps the arch perfectly symmetric.
        val middle = (width - 1) / 2
        val samples = 8 * (width + height) + 16
        val left = ArrayList<Pair<Int, Int>>()

        for (step in 0..samples) {
            val progress = step.toDouble() / samples
            val x: Double
            val y: Double

            if (!pointed) {
                val angle = Math.PI / 2 * progress
                x = halfWidth - halfWidth * cos(angle)
                y = top * sin(angle)
            } else {
                // Each side is a sixth of a circle around the opposite foot, stretched to the wanted height
                val angle = Math.PI / 3 * progress
                x = 2 * halfWidth * (1 - cos(angle))
                y = top * sin(angle) / sin(Math.PI / 3)
            }

            val cell = Pair(x.roundToInt().coerceIn(0, middle), y.roundToInt().coerceIn(0, height - 1))
            if (cell !in left) left.add(cell)
        }

        // Where the curve cuts a corner the block in the corner is left out, which keeps the arch one block thin
        var index = 1
        while (index < left.size - 1) {
            val before = left[index - 1]
            val after = left[index + 1]
            if (abs(before.first - after.first) == 1 && abs(before.second - after.second) == 1) left.removeAt(index) else index++
        }

        val cells = ArrayList(left)
        left.asReversed().forEach { (x, y) ->
            val mirrored = Pair(width - 1 - x, y)
            if (mirrored !in cells) cells.add(mirrored)
        }
        return cells
    }
}
