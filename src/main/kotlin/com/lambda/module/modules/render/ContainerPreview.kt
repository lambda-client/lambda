/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.lambda.module.modules.render

import com.lambda.Lambda.mc
import com.lambda.config.Tab
import com.lambda.config.entries.onValueChange
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.event.events.HudRenderEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.ContainerSerializer
import com.lambda.interaction.container.containers.external.DoubleChestContainer
import com.lambda.interaction.container.containers.external.EnderChestContainer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.InputUtils.isSatisfied
import com.lambda.util.KeyCode
import com.lambda.util.item.ItemStackUtils.bundleStacks
import com.lambda.util.item.ItemStackUtils.shulkerBoxStacks
import com.lambda.util.item.ItemUtils.BUNDLES
import com.lambda.util.item.ItemUtils.SHULKER_BOXES
import com.lambda.util.text.buildText
import com.lambda.util.text.literal
import net.minecraft.block.BarrelBlock
import net.minecraft.block.ChestBlock
import net.minecraft.block.EnderChestBlock
import net.minecraft.block.ShulkerBoxBlock
import net.minecraft.block.enums.ChestType
import net.minecraft.client.font.TextRenderer
import net.minecraft.client.gl.RenderPipelines
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.render.state.GuiRenderState
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState
import net.minecraft.client.gui.render.state.TextGuiElementRenderState
import net.minecraft.client.gui.screen.ingame.HandledScreen
import net.minecraft.client.gui.tooltip.TooltipComponent
import net.minecraft.client.render.item.KeyedItemRenderState
import net.minecraft.entity.LivingEntity
import net.minecraft.item.BlockItem
import net.minecraft.item.ItemDisplayContext
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.item.tooltip.TooltipData
import net.minecraft.screen.slot.Slot
import net.minecraft.text.Text
import net.minecraft.util.Colors
import net.minecraft.util.DyeColor
import net.minecraft.util.Identifier
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.hit.HitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.world.World
import org.joml.Matrix3x2f
import kotlin.math.max

object ContainerPreview : Module(
    name = "ContainerPreview",
    description = "Renders shulker box contents visually in tooltips",
    tag = ModuleTag.RENDER,
) {
    private const val CONTAINER_TOOLTIP_TAB = "Container Tooltip"
    private const val CONTENT_PREVIEW_TAB = "Content Preview"
    private const val WORLD_PREVIEW_TAB = "World Preview"

    @Tab(CONTAINER_TOOLTIP_TAB) private val lockKey by bindSetting("Lock Key", Bind(KeyCode.LeftShift.code, 0, -1), "Key to lock the tooltip in place for item interaction")
    @Tab(CONTAINER_TOOLTIP_TAB) private val colorTint by boolSetting("Color Tint", true, "Tint the background with the shulker box color")

    @Tab(CONTENT_PREVIEW_TAB) private val contentPreview by boolSetting("Content Preview", true, "Show a preview of the most common item in a container on the container item in inventories")
    @Tab(CONTENT_PREVIEW_TAB) private val previewItemScale by floatSetting("Item Scale", 11f, 1f..32f, 0.1f, "Scale of the item icons on a container item") { contentPreview }
    @Tab(CONTENT_PREVIEW_TAB) private val previewItemXOffset by floatSetting("Item X Offset", -2f, -32f..32f, 0.1f, "X offset of the item icons on a container item") { contentPreview }
    @Tab(CONTENT_PREVIEW_TAB) private val previewItemYOffset by floatSetting("Item Y Offset", 2f, -32f..32f, 0.1f, "Y offset of the item icons on a container item") { contentPreview }
    @Tab(CONTENT_PREVIEW_TAB) private val previewItemWeightedCount by boolSetting("Weighted Count", true, description = "Count items for preview in containers relative to max stack size") { contentPreview }
        .onValueChange { _, _ -> containerCache.clear() }

    @Tab(WORLD_PREVIEW_TAB) private val worldPreview by boolSetting("World Preview", true, "Shows a preview of a container's cached contents when looking at it")
    @Tab(WORLD_PREVIEW_TAB) private val worldPreviewScale by floatSetting("Preview Scale", 0.85f, 0.4f..1.5f, 0.05f, "Scale of the world container preview") { worldPreview }
    @Tab(WORLD_PREVIEW_TAB) private val worldPreviewYOffset by intSetting("Preview Y Offset", 14, -100..100, 1, "Vertical offset below the crosshair") { worldPreview }
    @Tab(WORLD_PREVIEW_TAB) private val worldPreviewEnderChest by boolSetting("Ender Chest", true, "Show cached Ender Chest contents when looking at an Ender Chest") { worldPreview }

    private var cachedWorldPos: BlockPos? = null
    private var cachedWorldTime: Long = 0L
    private var cachedWorldData: WorldPreviewData? = null

    init {
        listen<HudRenderEvent> { event ->
            if (!worldPreview || mc.currentScreen != null) return@listen
            val hit = mc.crosshairTarget as? BlockHitResult ?: return@listen
            if (hit.type != HitResult.Type.BLOCK) return@listen

            val pos = hit.blockPos
            val now = System.currentTimeMillis()
            val data = if (pos == cachedWorldPos && now - cachedWorldTime < 500L) {
                cachedWorldData
            } else {
                val resolved = resolveWorldPreview(pos)
                cachedWorldPos = pos
                cachedWorldTime = now
                cachedWorldData = resolved
                resolved
            } ?: return@listen

            renderWorldPreview(event.context, data)
        }
    }

    private val background = Identifier.ofVanilla("textures/gui/container/shulker_box.png")

    private var lockedSlot: Slot? = null
    private var lockedStack: ItemStack? = null
        set(value) {
            if (value !== field) lockedSlot = null
            field = value
        }
    private var lockedX: Int = 0
    private var lockedY: Int = 0

    @JvmStatic
    var isRenderingSubTooltip: Boolean = false
        private set

    // Cache for container contents summary
    val containerCache = object : LinkedHashMap<Int, ContainerPreviewInfo>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ContainerPreviewInfo>): Boolean {
            return size > 200
        }
    }

    private const val ROWS = 3
    private const val COLS = 9
    private const val SLOT_SIZE = 18
    private const val PADDING = 7
    private const val TITLE_HEIGHT = 14

    @JvmStatic
    val isLocked: Boolean
        get() = lockedSlot != null

    private fun getTooltipWidth() = PADDING + COLS * SLOT_SIZE + PADDING
    private fun getTooltipHeight() = TITLE_HEIGHT + ROWS * SLOT_SIZE + PADDING

    /**
     * Check if the mouse is over the locked tooltip area (for click blocking)
     */
    @JvmStatic
    fun isMouseOverLockedTooltip(mouseX: Int, mouseY: Int): Boolean {
        if (!isLocked) return false
        val width = getTooltipWidth()
        val height = getTooltipHeight()
        return mouseX >= lockedX && mouseX < lockedX + width &&
                mouseY >= lockedY && mouseY < lockedY + height
    }

    /**
     * Calculate text color based on background luminance.
     * Returns dark text for light backgrounds and white text for dark backgrounds.
     */
    private fun getTextColor(tintColor: Int): Int {
        val r = ((tintColor shr 16) and 0xFF) / 255f
        val g = ((tintColor shr 8) and 0xFF) / 255f
        val b = (tintColor and 0xFF) / 255f
        val luminance = 0.299f * r + 0.587f * g + 0.114f * b
        return if (luminance > 0.7f) Colors.DARK_GRAY else Colors.WHITE
    }

    @JvmStatic
    fun renderShulkerTooltip(
	    context: DrawContext,
	    textRenderer: TextRenderer,
	    mouseX: Int,
	    mouseY: Int
	) = runSafe {
        val handledScreen = mc.currentScreen as? HandledScreen<*> ?: return@runSafe
        val slot = handledScreen.focusedSlot ?: return@runSafe

        val width = getTooltipWidth()
        val height = getTooltipHeight()

        val lockKeyPressed = lockKey.isSatisfied()

        if (lockKeyPressed && lockedSlot == null) {
            lockedSlot = slot
            lockedX = calculateTooltipX(mouseX, width)
            lockedY = calculateTooltipY(mouseY, height)
        } else if (!lockKeyPressed && lockedSlot != null) {
            lockedSlot = null
        }

        if (isLocked) {
            renderLockedTooltipInternal(context, textRenderer)
            return@runSafe
        }

        renderTooltipForStack(context, textRenderer, slot.stack, calculateTooltipX(mouseX, width), calculateTooltipY(mouseY, height), false)
    }

    /**
     * Render the locked tooltip - called from mixin when we're locked
     */
    @JvmStatic
    fun renderLockedTooltip(context: DrawContext, textRenderer: TextRenderer) {
        lockedStack = lockedSlot?.stack
        if (!lockKey.isSatisfied() || lockedSlot?.stack?.isEmpty == true) {
            lockedSlot = null
            return
        }
        renderLockedTooltipInternal(context, textRenderer)
    }

    private fun renderLockedTooltipInternal(context: DrawContext, textRenderer: TextRenderer) {
        val stack = lockedStack ?: return
        renderTooltipForStack(context, textRenderer, stack, lockedX, lockedY, true)
    }

    private fun renderTooltipForStack(context: DrawContext, textRenderer: TextRenderer, stack: ItemStack, x: Int, y: Int, allowHover: Boolean) {
        val contents = getContainerContents(stack)
        val width = getTooltipWidth()

        val matrices = context.matrices
        matrices.pushMatrix()

        val tintColor = getContainerTintColor(stack)

        drawBackground(context, x, y, width, tintColor)
        val name = stack.name
        val textColor = getTextColor(tintColor)
        context.drawText(textRenderer, name, x + PADDING, y + 4, textColor, false)

        val slotsStartX = x + PADDING
        val slotsStartY = y + TITLE_HEIGHT

        val actualMouseX = (mc.mouse.x * mc.window.scaledWidth / mc.window.width).toInt()
        val actualMouseY = (mc.mouse.y * mc.window.scaledHeight / mc.window.height).toInt()

        var hoveredStack: ItemStack? = null
        var hoveredSlotX = 0
        var hoveredSlotY = 0

        for ((index, item) in contents.withIndex()) {
            if (index >= COLS * ROWS) break

            val slotCol = index % COLS
            val slotRow = index / COLS

            val slotX = slotsStartX + slotCol * SLOT_SIZE
            val slotY = slotsStartY + slotRow * SLOT_SIZE
            val itemX = slotX + 1
            val itemY = slotY + 1

            if (allowHover) {
                val isHovered = actualMouseX >= slotX && actualMouseX < slotX + SLOT_SIZE &&
                        actualMouseY >= slotY && actualMouseY < slotY + SLOT_SIZE

                if (isHovered && !item.isEmpty) {
                    context.fill(itemX, itemY, itemX + 16, itemY + 16, 0x80FFFFFF.toInt())
                    hoveredStack = item
                    hoveredSlotX = actualMouseX
                    hoveredSlotY = actualMouseY
                }
            }

            if (!item.isEmpty) {
                context.drawItem(item, itemX, itemY)
                context.drawStackOverlay(textRenderer, item, itemX, itemY)
            }
        }

        matrices.popMatrix()

	    hoveredStack?.let { stack ->
            matrices.pushMatrix()

            if (isPreviewableContainer(stack)) {
                val nestedWidth = getTooltipWidth()
                val nestedHeight = getTooltipHeight()
                val nestedX = calculateTooltipX(hoveredSlotX, nestedWidth)
                val nestedY = calculateTooltipY(hoveredSlotY, nestedHeight)
                renderTooltipForStack(context, textRenderer, stack, nestedX, nestedY, false)
            } else {
                isRenderingSubTooltip = true
                try {
                    context.drawItemTooltip(textRenderer, stack, hoveredSlotX, hoveredSlotY)
                } finally {
                    isRenderingSubTooltip = false
                }
            }
            matrices.popMatrix()
        }
    }

    private fun getContainerContents(stack: ItemStack): List<ItemStack> {
        return when {
            isShulkerBox(stack) -> stack.shulkerBoxStacks
            isEnderChest(stack) -> EnderChestContainer.stacks
            else -> emptyList()
        }
    }

    private fun getContainerTintColor(stack: ItemStack): Int {
        if (!colorTint) return 0xFFFFFFFF.toInt()

        return when {
            isShulkerBox(stack) -> {
                val color = getShulkerColor(stack)
                color?.entityColor ?: 0xFFFFFFFF.toInt()
            }
            isEnderChest(stack) -> 0xFF1E1E2E.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
    }

    private fun calculateTooltipX(mouseX: Int, width: Int): Int {
        val screenWidth = mc.window.scaledWidth
        var x = mouseX + 12
        if (x + width > screenWidth) {
            x = mouseX - width - 12
        }
        if (x < 0) x = 0
        return x
    }

    private fun calculateTooltipY(mouseY: Int, height: Int): Int {
        val screenHeight = mc.window.scaledHeight
        var y = mouseY - 12
        if (y + height > screenHeight) {
            y = screenHeight - height
        }
        if (y < 0) y = 0
        return y
    }

    private fun drawBackground(context: DrawContext, x: Int, y: Int, width: Int, tintColor: Int, rows: Int = ROWS) {
        // Draw the shulker box texture background with tint
        // The shulker_box.png texture is 176x166
        // Top part (title area): y=0 to y=17
        // Slot area: y=17 to y=89 (3 rows of 18px each + borders)
        // Bottom: y=160 onwards

        context.drawTexture(
            RenderPipelines.GUI_TEXTURED,
            background,
            x, y,
            0f, 0f,
            width, TITLE_HEIGHT,
            width, TITLE_HEIGHT,
            256, 256,
            tintColor
        )

        // Middle rows
	    (0 until rows).forEach { row ->
		    context.drawTexture(
			    RenderPipelines.GUI_TEXTURED,
			    background,
			    x, y + TITLE_HEIGHT + row * SLOT_SIZE,
			    0f, 17f,
			    width, SLOT_SIZE,
			    width, SLOT_SIZE,
			    256, 256,
			    tintColor
		    )
	    }

        // Bottom
        context.drawTexture(
            RenderPipelines.GUI_TEXTURED,
            background,
            x, y + TITLE_HEIGHT + rows * SLOT_SIZE,
            0f, 160f,
            width, PADDING,
            width, PADDING,
            256, 256,
            tintColor
        )
    }

    private fun resolveWorldPreview(pos: BlockPos): WorldPreviewData? {
        val world = mc.world ?: return null
        val state = world.getBlockState(pos)
        val block = state.block

        if (block is EnderChestBlock) {
            if (!worldPreviewEnderChest || EnderChestContainer.stacks.isEmpty()) return null
            val tint = if (colorTint) 0xFF1E1E2E.toInt() else 0xFFFFFFFF.toInt()
            return WorldPreviewData(block.name, EnderChestContainer.stacks, 3, tint)
        }

        if (block !is ChestBlock && block !is ShulkerBoxBlock && block !is BarrelBlock) return null

        var container = ContainerSerializer.loadContainer(pos)
        if (container == null && block is ChestBlock) {
            val chestType = state.get(ChestBlock.CHEST_TYPE)
            if (chestType != ChestType.SINGLE) {
                val otherPos = pos.offset(ChestBlock.getFacing(state))
                container = ContainerSerializer.loadContainer(otherPos)
            }
        }
        if (container == null) return null

        val rows = if (container is DoubleChestContainer || container.stacks.size > 27) 6 else 3
        val tint = if (colorTint && block is ShulkerBoxBlock) {
            block.color?.entityColor ?: 0xFFFFFFFF.toInt()
        } else {
            0xFFFFFFFF.toInt()
        }
        val title = if (rows == 6) Text.literal("Double Chest") else block.name
        return WorldPreviewData(title, container.stacks, rows, tint)
    }

    private fun renderWorldPreview(context: DrawContext, data: WorldPreviewData) {
        val textRenderer = mc.textRenderer
        val width = getTooltipWidth()
        val height = TITLE_HEIGHT + data.rows * SLOT_SIZE + PADDING
        val scale = worldPreviewScale
        val scaledW = (width * scale).toInt()
        val scaledH = (height * scale).toInt()

        val screenW = mc.window.scaledWidth
        val screenH = mc.window.scaledHeight
        val drawX = ((screenW - scaledW) / 2).coerceIn(4, (screenW - scaledW - 4).coerceAtLeast(4))
        var drawY = screenH / 2 + worldPreviewYOffset
        if (drawY + scaledH > screenH - 4) {
            drawY = (screenH / 2 - worldPreviewYOffset - scaledH).coerceAtLeast(4)
        }

        val matrices = context.matrices
        matrices.pushMatrix()
        matrices.translate(drawX.toFloat(), drawY.toFloat())
        matrices.scale(scale, scale)

        drawBackground(context, 0, 0, width, data.tintColor, data.rows)
        val textColor = getTextColor(data.tintColor)
        context.drawText(textRenderer, data.title, PADDING, 4, textColor, false)

        val maxSlots = COLS * data.rows
        for ((index, item) in data.stacks.withIndex()) {
            if (index >= maxSlots) break
            if (item.isEmpty) continue
            val col = index % COLS
            val row = index / COLS
            val itemX = PADDING + col * SLOT_SIZE + 1
            val itemY = TITLE_HEIGHT + row * SLOT_SIZE + 1
            context.drawItem(item, itemX, itemY)
            context.drawStackOverlay(textRenderer, item, itemX, itemY)
        }

        matrices.popMatrix()
    }

    private fun getShulkerColor(stack: ItemStack): DyeColor? {
        val item = stack.item
        if (item is BlockItem) {
            val block = item.block
            if (block is ShulkerBoxBlock) {
                return block.color
            }
        }
        return null
    }

    private fun getPreviewItemForContainer(container: ItemStack): ContainerPreviewInfo {
        val hash = container.hashCode()

        return containerCache.computeIfAbsent(hash) {
            val contents = container.shulkerBoxStacks + container.bundleStacks
            if (contents.isEmpty()) return@computeIfAbsent ContainerPreviewInfo(null, false)

            val group = contents.filter { stack -> stack.item != Items.AIR }
                .groupBy { stack -> stack.item }
                .map { (item, stacks) ->
                    val stackWeight = if (previewItemWeightedCount) 64f / item.maxCount else 1f
                    stacks.first() to (stacks.sumOf { it.count } * stackWeight)
                }
            val unique = group.size
            val mostCommon = group.maxByOrNull { (_, weightedCount) -> weightedCount }?.let { (stack, count) ->
                stack.copyWithCount(max(1, count.toInt().coerceAtMost(stack.maxCount)))
            }

            ContainerPreviewInfo(mostCommon, unique > 1)
        }
    }

    @JvmStatic
    fun isShulkerBox(stack: ItemStack) = stack.item in SHULKER_BOXES

    @JvmStatic
    fun isEnderChest(stack: ItemStack) = stack.item == Items.ENDER_CHEST && EnderChestContainer.stacks.isNotEmpty()

    @JvmStatic
    fun isPreviewableContainer(stack: ItemStack) = isShulkerBox(stack) || isEnderChest(stack)

    @JvmStatic
    fun isBundle(stack: ItemStack) = stack.item in BUNDLES

	@JvmStatic
	fun drawOnItem(drawContext: DrawContext, state: GuiRenderState, entity: LivingEntity?, world: World?, stack: ItemStack, x: Int, y: Int, seed: Int) {
        if (!contentPreview) return
		if (!isShulkerBox(stack) && !isBundle(stack)) return
        val preview = getPreviewItemForContainer(stack)
        if (preview.stack == null) return

		// Apply scaling
		val scale = previewItemScale / 16.0f
		val itemMatrix = Matrix3x2f(drawContext.matrices)

		// Required to center the icon correctly, due to how the item gets centered by the renderer
		val shift = 8 * (1 - scale) // 0 at scale 1.0, 8 at scale 0.0

		val newScreenX = ((x + previewItemXOffset + shift) / scale).toInt()
		val newScreenY = (((y - previewItemYOffset) + shift) / scale).toInt()

        itemMatrix.scale(scale, scale)

		val keyedItemRenderState = KeyedItemRenderState()
		mc.itemModelManager.clearAndUpdate(keyedItemRenderState, preview.stack, ItemDisplayContext.GUI, world, entity, seed)

		state.addItem(
			ItemGuiElementRenderState(
                preview.stack.item.name.toString(), itemMatrix, keyedItemRenderState, newScreenX, newScreenY, drawContext.scissorStack.peekLast()
			)
		)
        if (preview.hasMore) {
            state.addText(
                TextGuiElementRenderState(
                    mc.textRenderer, buildText {
                        literal("+")
                    }.asOrderedText(), itemMatrix, newScreenX + 14, newScreenY - 2, -1, Integer.MIN_VALUE, true, false, drawContext.scissorStack.peekLast()
                )
            )
        }
	}

    open class ContainerComponent(val stack: ItemStack) : TooltipData, TooltipComponent {
        override fun drawItems(textRenderer: TextRenderer, x: Int, y: Int, width: Int, height: Int, context: DrawContext) {}
        override fun getHeight(textRenderer: TextRenderer): Int = 0
        override fun getWidth(textRenderer: TextRenderer): Int = 0
    }

    data class ContainerPreviewInfo(val stack: ItemStack?, val hasMore: Boolean)

    private data class WorldPreviewData(
        val title: Text,
        val stacks: List<ItemStack>,
        val rows: Int,
        val tintColor: Int
    )
}
