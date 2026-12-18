package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The reordering rules of a `sortable="true"` list, as pure functions: the row keys,
 * the order a bound value asks for (Web `_applyListOrder()`), the value a drop
 * reports, and where a dragged row lands.
 */
class SortableListTest {

    private fun parse(ui: String): UiElement = Validator.validateUiTree(UiParser.parse(ui, "app/main.ui"), "app/main.ui")

    private fun list(ui: String): UiElement = parse("<window><list sortable=\"true\">$ui</list></window>").childElements.single()

    @Test
    fun rowKeysPreferValueThenLabelThenAnIndex() {
        val node = list(
            "<list-item value=\"a\">Apple</list-item>" +
                "<list-item>Cider</list-item>" +
                "<list-item> </list-item>",
        )
        assertEquals(listOf("a", "Cider", "item-3"), listOrderKeys(node))
        assertEquals("a,Cider,item-3", listOrderValue(listRows(node)))
    }

    @Test
    fun appliesABoundOrderToTheRows() {
        val node = list(
            "<list-item value=\"a\">A</list-item>" +
                "<list-item value=\"b\">B</list-item>" +
                "<list-item value=\"c\">C</list-item>",
        )
        assertEquals("a,b,c", listOrderValue(listNodes(node)))

        node.value = "c,a,b"
        val ordered = orderedListItems(node)
        assertEquals(
            listOf("c", "a", "b"),
            ordered.mapIndexed { index, row -> listRowKey(row, index) },
        )
    }

    @Test
    fun ignoresAnOrderThatWouldLoseOrDuplicateARow() {
        val node = list(
            "<list-item value=\"a\">A</list-item>" +
                "<list-item value=\"b\">B</list-item>",
        )
        val documentOrder = listNodes(node)

        // Unknown key.
        node.value = "a,zz"
        assertEquals(documentOrder, orderedListItems(node))

        // Missing row.
        node.value = "a"
        assertEquals(documentOrder, orderedListItems(node))

        // Duplicated key.
        node.value = "a,a"
        assertEquals(documentOrder, orderedListItems(node))

        // Not a string at all.
        node.value = 12
        assertEquals(documentOrder, orderedListItems(node))

        // A value that names every row exactly once is applied.
        node.value = "b, a "
        assertEquals(listOf("b", "a"), orderedListItems(node).mapIndexed { index, row -> listRowKey(row, index) })
    }

    @Test
    fun movesAKeyToItsNewSlot() {
        val keys = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "a", "c", "d"), movedKeys(keys, 0, 1))
        assertEquals(listOf("a", "c", "d", "b"), movedKeys(keys, 1, 3))
        assertEquals(listOf("d", "a", "b", "c"), movedKeys(keys, 3, 0))
        assertEquals(keys, movedKeys(keys, 2, 2))
        assertEquals(keys, movedKeys(keys, -1, 2))
        assertEquals(keys, movedKeys(keys, 1, 9))
    }

    @Test
    fun aDraggedRowLandsWhereTheFingerPassedTheMiddle() {
        val heights = listOf(60f, 60f, 60f, 60f)

        // Less than half of the next row: still in its own slot.
        assertEquals(0, dragTargetIndex(0, 20f, heights))
        // Past the middle of the first neighbour: one slot down.
        assertEquals(1, dragTargetIndex(0, 70f, heights))
        // All the way down, clamped at the last row.
        assertEquals(3, dragTargetIndex(0, 10_000f, heights))
        // Upwards mirrors the same rule, clamped at the first row.
        assertEquals(2, dragTargetIndex(3, -70f, heights))
        assertEquals(0, dragTargetIndex(3, -10_000f, heights))
        assertEquals(1, dragTargetIndex(1, 0f, heights))
    }

    @Test
    fun unevenRowsUseTheirOwnHeights() {
        // A tall row (120) then a short one (40): the tall row has to travel further.
        val heights = listOf(120f, 40f)
        assertEquals(0, dragTargetIndex(0, 75f, heights))
        assertEquals(1, dragTargetIndex(0, 85f, heights))
        assertEquals(1, dragTargetIndex(1, -75f, heights))
        assertEquals(0, dragTargetIndex(1, -85f, heights))
    }

    @Test
    fun anEmptyListKeepsItsIndex() {
        assertEquals(0, dragTargetIndex(0, 100f, emptyList()))
        assertEquals(2, dragTargetIndex(2, 100f, listOf(60f)))
    }

    /** The rows in document order, which is what an invalid value must fall back to. */
    private fun listNodes(node: UiElement): List<UiElement> = listRows(node)
}
