package com.lambda.module.modules.render.ruler

import com.lambda.Lambda
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.SafeContext
import com.lambda.event.events.ButtonEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.text
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.render.ruler.LockedStore.Locked
import com.lambda.threading.runSafe
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.InputUtils.isSatisfied
import net.minecraft.util.hit.HitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import net.minecraft.util.math.Vec3i
import net.minecraft.world.RaycastContext
import org.lwjgl.glfw.GLFW
import java.awt.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

@Suppress("unused")
object Ruler : Module(
    name = "Ruler",
    description = "Measures lines and boxes of blocks, lays out circles and keeps them as a layout",
    tag = ModuleTag.RENDER,
) {
    enum class Mode { Tape, Box, Circle, Arch }

    enum class ArchStyle { Round, Pointed }

    enum class ArchDirection {
        Up,

        Down
    }

    enum class CircleOrientation {
        Flat,

        Upright
    }

    enum class CircleMode {
        Scroll,

        Preset
    }

    data class Shape(
        val blocks: List<BlockPos>,
        val points: Set<BlockPos>,
        val bounds: Box,
        val label: String,
        val preview: Boolean,
    )

    // Lambda only accepts settings that are declared as properties of the module
    private val modeSetting = enumSetting("Mode", Mode.Tape, "Tape measures a straight line. Box measures a wall or a box. Circle lays out a circle. Arch spans an arch between two points")
    private val circleModeSetting = enumSetting("Circle Mode", CircleMode.Scroll, "Scroll resizes the circle with the scroll wheel. Preset places a circle of the size set below") { mode == Mode.Circle }
    private val circleSizeSetting = intSetting("Circle Size", 9, 1..MAX_SIZE, 1, "Diameter of the circle placed in the Preset circle mode", " blocks") { mode == Mode.Circle && circleMode == CircleMode.Preset }

    private val circleOrientationSetting = enumSetting("Circle Orientation", CircleOrientation.Flat, "Flat lays the circle on the ground. Upright stands it up like a wheel, facing you when you place it") { mode == Mode.Circle }

    private val archDirectionSetting = enumSetting("Arch Direction", ArchDirection.Up, "Up stands the arch on its two points. Down hangs it below them") { mode == Mode.Arch }
    private val archStyleSetting = enumSetting("Arch Style", ArchStyle.Round, "Round is half of a circle or oval. Pointed comes to a tip like a gothic arch") { mode == Mode.Arch }

    var mode by modeSetting
    var circleMode by circleModeSetting
    var circleSize by circleSizeSetting
    var archStyle by archStyleSetting
    var archDirection by archDirectionSetting
    var circleOrientation by circleOrientationSetting

    private val setPointBind: Bind by bindSetting("Set Point", Bind(0, 0, GLFW.GLFW_MOUSE_BUTTON_RIGHT), "Tape, Box and Arch: sets point 1, then point 2, then starts over. Circle: places the circle. Cut mode: removes the locked block you look at")
        .onPress { if (mc.currentScreen == null && setPoint()) it.cancel() }
    private val pinBind: Bind by bindSetting("Pin Point 2", Bind(GLFW.GLFW_KEY_G, 0), "Tape and Arch: holds point 2 where it is. While it is pinned the scroll wheel raises the line or changes the height of the arch, otherwise it moves point 2")
        .onPress { if (mc.currentScreen == null) togglePin() }
    private val lockBind: Bind by bindSetting("Lock", Bind(GLFW.GLFW_KEY_ENTER, 0), "Keeps the current shape in place and lets you start the next one. Locked shapes are saved")
        .onPress { if (mc.currentScreen == null) lock() }
    private val cutBind: Bind by bindSetting("Cut Mode", Bind(GLFW.GLFW_KEY_K, 0), "Turns cut mode on and off. In cut mode Set Point removes single blocks from locked shapes and Unlock Last puts the last one back")
        .onPress { if (mc.currentScreen == null) toggleCutMode() }
    private val unlockBind: Bind by bindSetting("Unlock Last", Bind(GLFW.GLFW_KEY_BACKSPACE, 0), "Removes the shape that was locked last. In cut mode it puts back the block that was cut last")
        .onPress { if (mc.currentScreen == null) unlockLast() }
    private val clearLockedBind: Bind by bindSetting("Clear Locked", Bind.EMPTY, "Removes every locked shape of this world and dimension")
        .onPress { if (mc.currentScreen == null) clearLocked() }
    private val clearBind: Bind by bindSetting("Clear", Bind(GLFW.GLFW_KEY_DELETE, 0), "Removes the current shape. Locked shapes stay")
        .onPress { if (mc.currentScreen == null) clear() }
    private val scrollKey: Bind by bindSetting("Scroll Key", Bind.EMPTY, "When bound, the scroll wheel only edits the shape while this is held. Leave unbound to always use the scroll wheel")

    private val range by doubleSetting("Range", 128.0, 5.0..512.0, 1.0, "How far from the camera a block can be picked", " blocks")
    private val preview by boolSetting("Preview", true, "Shows the shape at the block you are looking at before it is placed")
    private val throughWalls by boolSetting("Through Walls", true, "Draws the shapes through blocks")
    private val worldLabel by boolSetting("World Label", true, "Shows the measurement above the shape")
    private val screenLabel by boolSetting("Screen Label", true, "Shows the measurement under the crosshair")
    private val lockedLabels by boolSetting("Locked Labels", true, "Shows the measurement above locked shapes too")
    private val maxBlocks by intSetting("Max Blocks", 4096, 64..32768, 64, "Shapes with more blocks than this are drawn as a single box")
    private val lineColor by colorSetting("Line Color", Color(80, 200, 255, 60), "Color of the blocks of the shape")
    private val pointColor by colorSetting("Point Color", Color(255, 200, 60, 110), "Color of the points you placed")
    private val lockedColor by colorSetting("Locked Color", Color(120, 255, 140, 60), "Color of locked shapes")
    private val cutColor by colorSetting("Cut Color", Color(255, 70, 70, 130), "Color of the locked block that Set Point would remove in cut mode")

    const val MAX_SIZE = 512

    // Tape and Box share their two points. Tape draws a straight line between them, Box the box around them
    var start: BlockPos? = null; private set
    var end: BlockPos? = null; private set

    var lineRaise = 0; private set

    // Circle. The diameter is only used by the Scroll circle mode
    var center: BlockPos? = null; private set
    var diameter = 1; private set

    var circleHeight = 1; private set

    var pinned = false; private set

    var circleFacing = 0; private set
    private var previewFacing = 0

    var archHeight: Int? = null; private set

    var lockedShapes: List<Shape> = emptyList(); private set
    private var lockedEntries: List<Locked> = emptyList()

    var cutMode = false; private set

    var cutTarget: BlockPos? = null; private set
    private val cutHistory = ArrayList<Long>()

    private var dimension: String? = null
    private var hovered: BlockPos? = null

    // The shapes are only rebuilt when something they are made from changes
    private var shapeKey: Any? = null
    private var cachedShape: Shape? = null
    private var lockedKey: Any? = null

    init {
        ScreenLabel.register()

        listen<TickEvent.Pre> {
            // The shape being edited does not carry over to another dimension, locked ones are kept per dimension
            if (dimension != null && dimension != dimensionKey()) clear()

            // A placed circle follows the orientation setting, a circle that is stood up faces the camera
            previewFacing = facing()
            if (center != null && (circleFacing == 0) != (circleOrientation == CircleOrientation.Flat)) circleFacing = previewFacing

            hovered = if (!cutMode && preview && wantsPreview()) targetBlock() else null
            refreshLocked()
            cutTarget = if (cutMode) lockedBlockUnderCrosshair() else null
        }

        listen<ButtonEvent.Mouse.Scroll> { event ->
            if (mc.currentScreen != null) return@listen
            if (scrollKey != Bind.EMPTY && !scrollKey.isSatisfied()) return@listen

            val steps = sign(event.delta.y).toInt()
            if (steps != 0 && scroll(steps)) event.cancel()
        }

        listen<ButtonEvent.Keyboard.Press> { event ->
            if (mc.currentScreen != null || !event.isPressed) return@listen

            val direction = when (event.keyCode) {
                GLFW.GLFW_KEY_RIGHT -> screenRight()
                GLFW.GLFW_KEY_LEFT -> screenRight().multiply(-1)
                GLFW.GLFW_KEY_UP -> screenUp()
                GLFW.GLFW_KEY_DOWN -> screenUp().multiply(-1)
                else -> return@listen
            }

            if (moveCircle(direction)) event.cancel()
        }

        immediateRenderer("Ruler Renderer", depthTest = { !throughWalls }) {
            ScreenLabel.text = null

            // Lambda Loader always runs the newest Lambda, which can drop a function this addon was
            // built with. Turning the module off is better than crashing the game.
            try {
                runSafe {
                    val camera = cameraPos()

                    lockedShapes.forEach { draw(it, lockedColor, lockedColor, camera, lockedLabels, it.label) }

                    if (cutMode) {
                        cutTarget?.let { pos -> box(pos) { colors(cutColor, opaque(cutColor)) } }
                        if (screenLabel) ScreenLabel.text = "Cut mode"
                    }

                    val shape = currentShape() ?: return@runSafe
                    val label = when {
                        shape.preview -> "${shape.label} (preview)"
                        pinned && usesPin() -> "${shape.label}, point 2 pinned"
                        else -> shape.label
                    }

                    draw(shape, lineColor, pointColor, camera, worldLabel, label)
                    if (screenLabel && !cutMode) ScreenLabel.text = label
                }
            } catch (e: LinkageError) {
                Lambda.LOG.error("Ruler is not compatible with this Lambda version and was disabled. Rebuild the addon against it.", e)
                ScreenLabel.text = null
                disable()
            }
        }

        onDisable {
            clear()
            cutMode = false
            cutTarget = null
        }
    }

    private fun RenderBuilder.draw(shape: Shape, color: Color, points: Color, camera: Vec3d, labeled: Boolean, label: String) {
        if (shape.blocks.isEmpty()) {
            box(shape.bounds) { colors(color, opaque(color)) }
            shape.points.forEach { pos -> box(pos) { colors(points, opaque(points)) } }
        } else shape.blocks.forEach { pos ->
            val blockColor = if (pos in shape.points) points else color
            box(pos) { colors(blockColor, opaque(blockColor)) }
        }

        if (!labeled) return

        val bounds = shape.bounds
        val top = Vec3d((bounds.minX + bounds.maxX) / 2, bounds.maxY + 0.75, (bounds.minZ + bounds.maxZ) / 2)
        // Keeps the label readable when the shape is far away
        val size = max(0.5, camera.distanceTo(top) * 0.04).toFloat()
        text(label, top, size)
    }

    private fun SafeContext.setPoint(): Boolean {
        if (cutMode) {
            cut()
            // A click that missed must not use the item in the player's hand
            return true
        }

        val target = targetBlock() ?: return false
        dimension = dimensionKey()

        when (mode) {
            Mode.Tape, Mode.Box, Mode.Arch -> {
                val first = start

                if (first == null || end != null) {
                    start = target
                    end = null
                    lineRaise = 0
                    archHeight = null
                    pinned = false
                    info("Point 1 set at ${target.toShortString()}. Click another block or scroll to extend")
                } else {
                    end = target
                    lineRaise = 0

                    val dx = abs(target.x - first.x)
                    val dy = abs(target.y - first.y)
                    val dz = abs(target.z - first.z)

                    if (mode == Mode.Tape) {
                        val straight = sqrt((dx * dx + dy * dy + dz * dz).toDouble())
                        info(
                            "Point 2 set at ${target.toShortString()}: ${count(Shapes.line(first.cell, target.cell).size)} " +
                                    "(X $dx, Y $dy, Z $dz, straight line ${"%.2f".format(straight)}). Scroll to move this point, press Pin Point 2 to raise the line instead"
                        )
                    } else if (mode == Mode.Arch) {
                        info("Point 2 set at ${target.toShortString()}. Scroll to move this point, press Pin Point 2 to change the height of the arch instead")
                    } else info("Point 2 set at ${target.toShortString()}: ${dx + 1} x ${dy + 1} x ${dz + 1}")
                }
            }

            Mode.Circle -> {
                center = target
                circleFacing = facing()
                info("Circle placed at ${target.toShortString()}, ${count(activeDiameter())} wide" + if (circleMode == CircleMode.Scroll) ". Scroll to resize, look up and scroll to raise, arrow keys to move" else ". Look up and scroll to raise, arrow keys to move")
            }
        }
        return true
    }

    private fun SafeContext.scroll(steps: Int): Boolean {
        if (cutMode) return false

        when (mode) {
            Mode.Tape, Mode.Box, Mode.Arch -> {
                val first = start ?: return false
                val last = end
                val direction = lookDirection()

                // Only the pin decides between moving point 2 and raising the shape, never where the camera looks
                if (pinned && last != null && mode == Mode.Arch) {
                    val current = archHeight ?: Shapes.archDefaultHeight(Shapes.line(first.cell, last.cell).size)
                    archHeight = (current + steps).coerceIn(1, MAX_SIZE)
                    return true
                }

                if (pinned && last != null && mode == Mode.Tape) {
                    // A line that points straight up has no side to raise it from
                    val upright = last.x == first.x && last.z == first.z
                    if (!upright) lineRaise = (lineRaise + steps).coerceIn(-(MAX_SIZE - 1), MAX_SIZE - 1)
                    return true
                }

                val moved = (last ?: first).add(direction.multiply(steps))

                // Keeps the shape from growing without limit
                if (abs(moved.x - first.x) >= MAX_SIZE || abs(moved.y - first.y) >= MAX_SIZE || abs(moved.z - first.z) >= MAX_SIZE) return true

                end = moved
            }

            Mode.Circle -> {
                if (center == null) return false

                when {
                    lookDirection().y > 0 -> circleHeight = (circleHeight + steps).coerceIn(1, MAX_SIZE)
                    circleMode == CircleMode.Scroll -> diameter = (diameter + steps).coerceIn(1, MAX_SIZE)
                    else -> return false
                }
            }
        }
        return true
    }

    private fun SafeContext.togglePin() {
        if (cutMode || !usesPin()) return

        if (end == null) {
            info("Set point 2 first, then it can be pinned")
            return
        }

        pinned = !pinned
        val raises = if (mode == Mode.Arch) "changes the height of the arch" else "raises the line"
        info(if (pinned) "Point 2 pinned. The scroll wheel now $raises" else "Point 2 released. The scroll wheel moves it again")
    }

    private fun usesPin() = mode == Mode.Tape || mode == Mode.Arch

    private fun SafeContext.facing(): Int {
        if (circleOrientation == CircleOrientation.Flat) return 0

        val look = lookVector()
        return if (abs(look.x) >= abs(look.z)) (if (look.x >= 0) 1 else 2) else (if (look.z >= 0) 3 else 4)
    }

    private fun moveCircle(direction: Vec3i): Boolean {
        if (mode != Mode.Circle) return false
        center = (center ?: return false).add(direction)
        return true
    }

    private fun SafeContext.lock(): Boolean {
        val entry = when (mode) {
            Mode.Tape, Mode.Box -> {
                val first = start ?: return false
                locked(first, end ?: first, raise = if (mode == Mode.Tape) lineRaise else 0)
            }

            Mode.Circle -> {
                val middle = center ?: return false
                locked(middle, middle, size = activeDiameter(), height = circleHeight, orient = circleFacing)
            }

            Mode.Arch -> {
                val first = start ?: return false
                val last = end ?: return false
                // The size holds the style of an arch
                locked(first, last, size = archStyle.ordinal, height = archHeight ?: 0, orient = archDirection.ordinal)
            }
        }

        LockedStore.add(entry)
        refreshLocked()

        // The size of the circle is kept so that the next one can be placed the same way
        start = null
        end = null
        lineRaise = 0
        archHeight = null
        center = null
        pinned = false

        info("Locked. ${count(lockedShapes.size, "shape")} locked here")
        return true
    }

    private fun SafeContext.locked(a: BlockPos, b: BlockPos, raise: Int = 0, size: Int = 0, height: Int = 0, orient: Int = 0) =
        Locked(worldKey(), dimensionKey(), mode.name, a.x, a.y, a.z, b.x, b.y, b.z, raise, size, height, orient = orient)

    private fun SafeContext.unlockLast() {
        if (cutMode) {
            undoCut()
            return
        }

        if (LockedStore.removeLast(worldKey(), dimensionKey())) {
            refreshLocked()
            info("Removed the last locked shape. ${count(lockedShapes.size, "shape")} locked here")
        }
    }

    private fun SafeContext.clearLocked() {
        val removed = LockedStore.removeAll(worldKey(), dimensionKey())
        refreshLocked()
        if (removed > 0) info("Removed ${count(removed, "locked shape")}")
    }

    fun forgetAllLocked() {
        LockedStore.clear()
        lockedKey = null
        lockedShapes = emptyList()
    }

    private fun SafeContext.refreshLocked() {
        val world = worldKey()
        val dimension = dimensionKey()
        val key = listOf(world, dimension, LockedStore.version, maxBlocks)
        if (key == lockedKey) return

        lockedKey = key

        val built = LockedStore.entries(world, dimension).mapNotNull { entry ->
            val a = BlockPos(entry.ax, entry.ay, entry.az)
            val b = BlockPos(entry.bx, entry.by, entry.bz)

            val shape = when (entry.kind) {
                Mode.Tape.name -> tapeShape(a, b, entry.raise, preview = false)
                Mode.Box.name -> boxShape(a, b)
                Mode.Circle.name -> circleShape(a, entry.size.coerceIn(1, MAX_SIZE), entry.height.coerceIn(1, MAX_SIZE), entry.orient, preview = false)
                Mode.Arch.name -> archShape(a, b, entry.height.takeIf { it > 0 }, ArchStyle.entries.getOrElse(entry.size) { ArchStyle.Round }, down = entry.orient == ArchDirection.Down.ordinal, preview = false)
                else -> return@mapNotNull null
            }

            val cuts = entry.cuts.orEmpty().toSet()
            val kept = shape.blocks.filter { it.asLong() !in cuts }
            val removed = shape.blocks.toSet().size - kept.toSet().size

            entry to if (removed == 0) shape else shape.copy(blocks = kept, points = emptySet(), label = "${shape.label}, $removed cut")
        }

        lockedEntries = built.map { it.first }
        lockedShapes = built.map { it.second }
    }

    private fun SafeContext.toggleCutMode() {
        cutMode = !cutMode
        cutTarget = null
        info(if (cutMode) "Cut mode on. Set Point removes the locked block you look at, Unlock Last puts the last one back" else "Cut mode off")
    }

    private fun SafeContext.cut(): Boolean {
        refreshLocked()
        val target = lockedBlockUnderCrosshair() ?: return false
        val key = target.asLong()

        lockedEntries.forEachIndexed { index, entry ->
            if (target in lockedShapes[index].blocks) LockedStore.replace(entry, entry.copy(cuts = entry.cuts.orEmpty() + key))
        }

        cutHistory.add(key)
        refreshLocked()
        cutTarget = lockedBlockUnderCrosshair()
        return true
    }

    private fun SafeContext.undoCut() {
        val key = cutHistory.removeLastOrNull() ?: return

        LockedStore.entries(worldKey(), dimensionKey()).forEach { entry ->
            val cuts = entry.cuts.orEmpty()
            if (key in cuts) LockedStore.replace(entry, entry.copy(cuts = cuts - key))
        }
        refreshLocked()
    }

    private fun SafeContext.lockedBlockUnderCrosshair(): BlockPos? {
        val from = cameraPos()
        val to = from.add(lookVector().multiply(range))

        var closest: BlockPos? = null
        var closestDistance = Double.MAX_VALUE

        lockedShapes.forEach { shape ->
            if (shape.blocks.isEmpty()) return@forEach
            if (!shape.bounds.contains(from) && shape.bounds.raycast(from, to).isEmpty) return@forEach

            shape.blocks.forEach { pos ->
                val hit = Box(pos).raycast(from, to).orElse(null) ?: return@forEach
                val distance = hit.squaredDistanceTo(from)
                if (distance < closestDistance) {
                    closestDistance = distance
                    closest = pos
                }
            }
        }
        return closest
    }

    private fun SafeContext.worldKey(): String =
        mc.currentServerEntry?.address?.let { "server:$it" }
            ?: mc.server?.saveProperties?.levelName?.let { "world:$it" }
            ?: "unknown"

    private fun SafeContext.dimensionKey(): String = world.registryKey.value.toString()

    private fun wantsPreview() = when (mode) {
        Mode.Tape, Mode.Box, Mode.Arch -> start != null && end == null
        Mode.Circle -> circleMode == CircleMode.Preset && center == null
    }

    private fun activeDiameter() = if (circleMode == CircleMode.Preset) circleSize else diameter

    fun currentShape(): Shape? {
        val key = listOf(mode, circleMode, start, end, lineRaise, center, activeDiameter(), circleHeight, archHeight, archStyle, archDirection, circleFacing, previewFacing, hovered, maxBlocks)
        if (key != shapeKey) {
            shapeKey = key
            cachedShape = when (mode) {
                Mode.Tape -> start?.let { first ->
                    val last = end ?: hovered ?: first
                    tapeShape(first, last, lineRaise, preview = end == null && last != first)
                }

                Mode.Box -> start?.let { first ->
                    val last = end ?: hovered ?: first
                    boxShape(first, last, preview = end == null && last != first)
                }

                Mode.Arch -> start?.let { first ->
                    val last = end ?: hovered ?: first
                    archShape(first, last, archHeight, archStyle, down = archDirection == ArchDirection.Down, preview = end == null && last != first)
                }

                Mode.Circle -> (center ?: hovered)?.let { anchor ->
                    circleShape(anchor, activeDiameter(), if (center == null) 1 else circleHeight, if (center == null) previewFacing else circleFacing, preview = center == null)
                }
            }
        }
        return cachedShape
    }

    private fun tapeShape(first: BlockPos, last: BlockPos, raise: Int, preview: Boolean): Shape {
        val bounds = Box.enclosing(first, last)
        val points = setOf(first, last)
        val line = Shapes.line(first.cell, last.cell).map { it.pos }

        if (raise == 0) return Shape(line, points, bounds, count(line.size), preview)

        // Every block of the line is stacked, which makes a wall that follows the line
        val layers = if (raise > 0) 0..raise else raise..0
        val total = line.size.toLong() * layers.count()
        val blocks = if (total > maxBlocks) emptyList() else layers.flatMap { layer -> line.map { it.up(layer) } }
        val raisedBounds = bounds.union(bounds.offset(0.0, raise.toDouble(), 0.0))

        return Shape(blocks, points, raisedBounds, "${line.size} x ${layers.count()} ($total blocks)", preview)
    }

    private fun boxShape(first: BlockPos, last: BlockPos, preview: Boolean = false): Shape {
        val size = Shapes.boxSize(first.cell, last.cell)
        val volume = Shapes.boxVolume(first.cell, last.cell)
        val sides = listOf(size.x, size.y, size.z)
        val label = when (sides.count { it > 1 }) {
            0, 1 -> count(volume)
            2 -> "${sides.filter { it > 1 }.joinToString(" x ")} ($volume blocks)"
            else -> "${sides.joinToString(" x ")} ($volume blocks)"
        }

        // Only the outside of a box is drawn, its inside could not be seen anyway
        val blocks =
            if (Shapes.boxShellCount(first.cell, last.cell) > maxBlocks) emptyList()
            else Shapes.boxShell(first.cell, last.cell).map { it.pos }

        return Shape(blocks, setOf(first, last), Box.enclosing(first, last), label, preview)
    }

    private fun archShape(first: BlockPos, last: BlockPos, height: Int?, style: ArchStyle, down: Boolean, preview: Boolean): Shape {
        val base = Shapes.line(first.cell, last.cell).map { it.pos }
        val tall = (height ?: Shapes.archDefaultHeight(base.size)).coerceIn(1, MAX_SIZE)
        val way = if (down) -1 else 1
        val arch = Shapes.arch(base.size, tall, pointed = style == ArchStyle.Pointed).map { (along, up) -> base[along].up(up * way) }

        val blocks = if (arch.size > maxBlocks) emptyList() else arch
        val bounds = Box.enclosing(first, last).let { it.union(it.offset(0.0, (tall - 1.0) * way, 0.0)) }
        val name = if (down) "hanging arch" else "arch"

        return Shape(blocks, setOf(first, last), bounds, "${base.size} wide, $tall high $name (${count(arch.size)})", preview)
    }

    private fun circleShape(anchor: BlockPos, size: Int, height: Int, facing: Int, preview: Boolean): Shape {
        fun place(u: Int, v: Int, layer: Int) = when (facing) {
            1 -> anchor.add(layer, v, u)
            2 -> anchor.add(-layer, v, u)
            3 -> anchor.add(u, v, layer)
            4 -> anchor.add(u, v, -layer)
            else -> anchor.add(u, layer, v)
        }

        val upright = facing in 1..4
        val ring = Shapes.circle(size)
        val total = ring.size.toLong() * height
        val blocks = if (total > maxBlocks) emptyList() else (0 until height).flatMap { layer -> ring.map { (u, v) -> place(u, v, layer) } }
        val min = Shapes.circleMinOffset(size)
        val bounds = Box.enclosing(place(min, min, 0), place(min + size - 1, min + size - 1, height - 1))
        // The anchor is the middle of circles with an odd size, even ones have no middle block
        val points = if (size % 2 == 1) setOf(anchor) else emptySet()

        val shown = if (blocks.isEmpty()) blocks else if (size > 1 && size % 2 == 1) blocks + anchor else blocks
        val name = if (upright) "upright circle" else "circle"
        val label = if (height == 1) "$size wide $name (${count(total)})" else "$size wide, $height ${if (upright) "deep" else "high"} $name (${count(total)})"

        return Shape(shown, points, bounds, label, preview)
    }

    private fun SafeContext.targetBlock(): BlockPos? {
        val from = cameraPos()
        val to = from.add(lookVector().multiply(range))

        val hit = world.raycast(
            RaycastContext(from, to, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player)
        )

        return if (hit.type == HitResult.Type.BLOCK) hit.blockPos.toImmutable() else null
    }

    private fun SafeContext.cameraPos(): Vec3d = mc.gameRenderer.camera.pos

    private fun SafeContext.lookVector(): Vec3d =
        mc.gameRenderer.camera.let { Vec3d.fromPolar(it.pitch, it.yaw) }

    private fun SafeContext.lookDirection(): Vec3i = lookVector().let { look ->
        val x = abs(look.x)
        val y = abs(look.y)
        val z = abs(look.z)

        when {
            y >= x && y >= z -> Vec3i(0, sign(look.y).toInt(), 0)
            x >= z -> Vec3i(sign(look.x).toInt(), 0, 0)
            else -> Vec3i(0, 0, sign(look.z).toInt())
        }
    }

    private fun SafeContext.screenRight(): Vec3i {
        val yaw = Math.toRadians(mc.gameRenderer.camera.yaw.toDouble())
        val x = -kotlin.math.cos(yaw)
        val z = -kotlin.math.sin(yaw)

        return if (abs(x) >= abs(z)) Vec3i(sign(x).toInt(), 0, 0) else Vec3i(0, 0, sign(z).toInt())
    }

    private fun SafeContext.screenUp(): Vec3i {
        val camera = mc.gameRenderer.camera
        val up = Vec3d.fromPolar(camera.pitch - 90f, camera.yaw)
        val x = abs(up.x)
        val z = abs(up.z)

        return when {
            abs(up.y) >= sqrt(x * x + z * z) -> Vec3i(0, 1, 0)
            // Ties go the other way than in screenRight so that the two never share an axis
            z >= x -> Vec3i(0, 0, sign(up.z).toInt())
            else -> Vec3i(sign(up.x).toInt(), 0, 0)
        }
    }

    private val BlockPos.cell get() = Cell(x, y, z)
    private val Cell.pos get() = BlockPos(x, y, z)

    private fun count(amount: Number, unit: String = "block") = if (amount.toLong() == 1L) "1 $unit" else "$amount ${unit}s"

    private fun opaque(color: Color) = Color(color.red, color.green, color.blue, 255)

    fun clear() {
        start = null
        end = null
        lineRaise = 0
        archHeight = null
        pinned = false
        center = null
        circleFacing = 0
        diameter = 1
        circleHeight = 1
        dimension = null
        hovered = null
        ScreenLabel.text = null
    }
}
