package com.vpr.screenlate.dictionaries

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import java.util.UUID
import org.junit.Test

class TaskItemsTest {
    private fun task(name: String, state: ImportTask.State) =
        ImportTask(UUID.randomUUID(), name, state, percent = null, titles = emptyList(), error = null)

    @Test
    fun `waiting tasks share one card in the place of the first`() {
        val failed = task("Jiten", ImportTask.State.FAILED)
        val a = task("A", ImportTask.State.QUEUED)
        val running = task("Model", ImportTask.State.IMPORTING)
        val b = task("B", ImportTask.State.QUEUED)

        val items = taskItems(listOf(failed, a, running, b))

        assertThat(items).containsExactly(
            TaskItem.One(failed),
            TaskItem.Waiting(listOf(a, b)),
            TaskItem.One(running),
        ).inOrder()
    }

    @Test
    fun `a single waiting task keeps its own card`() {
        val running = task("Model", ImportTask.State.IMPORTING)
        val a = task("A", ImportTask.State.QUEUED)

        assertThat(taskItems(listOf(running, a))).containsExactly(TaskItem.One(running), TaskItem.One(a)).inOrder()
        assertThat(taskItems(emptyList())).isEmpty()
    }
}
