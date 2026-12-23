package com.habit.app

import com.habit.app.ui.components.TaskIconCategory
import com.habit.app.ui.components.TaskIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskIconsTest {

    @Test
    fun registryContainsExactly40CuratedUniqueIconsAcross8Categories() {
        assertEquals(40, TaskIcons.all.size)
        assertEquals(40, TaskIcons.all.map { it.key }.distinct().size)
        assertEquals(8, TaskIconCategory.entries.size)

        TaskIconCategory.entries.forEach { category ->
            val iconsInCategory = TaskIcons.byCategory[category].orEmpty()
            assertEquals(
                "Expected 5 icons in category ${category.displayName}",
                5,
                iconsInCategory.size
            )
        }
    }

    @Test
    fun defaultKeyAndUnknownFallbackResolveCleanly() {
        val defaultSpec = TaskIcons.specFor(TaskIcons.DEFAULT_KEY)
        assertEquals("task", defaultSpec.key)

        val fallbackIcon = TaskIcons.resolve("non_existent_key_123")
        assertNotNull(fallbackIcon)
        assertTrue(fallbackIcon == TaskIcons.resolve(TaskIcons.DEFAULT_KEY))
    }
}
