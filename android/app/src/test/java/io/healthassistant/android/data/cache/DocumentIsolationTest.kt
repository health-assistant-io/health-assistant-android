package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.data.DocumentSummary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two-patient isolation for the documents hub: two connection-scoped caches
 * over one Room file never expose each other's rows, and a reconcile for one
 * patient cannot delete the other patient's documents.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentIsolationTest {
    private lateinit var db: ObservationDatabase
    private lateinit var a: RoomCaches
    private lateinit var b: RoomCaches

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        a = RoomCaches(db, "conn-a")
        b = RoomCaches(db, "conn-b")
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `each connection sees only its own documents including exam-less ones`() =
        runTest {
            a.documents.storeAll(
                listOf(
                    DocumentSummary(id = "a-no-exam", filename = "a-letter.pdf"),
                    DocumentSummary(id = "a-exam", filename = "a-lab.pdf", examinationId = "exam-a"),
                ),
            )
            b.documents.storeAll(listOf(DocumentSummary(id = "b-no-exam", filename = "b-letter.pdf")))

            assertEquals(
                listOf("a-exam", "a-no-exam").sorted(),
                a.documents
                    .observeAll()
                    .first()
                    .map { it.id }
                    .sorted(),
            )
            assertEquals(
                listOf("b-no-exam"),
                b.documents
                    .observeAll()
                    .first()
                    .map { it.id },
            )
        }

    @Test
    fun `a reconcile of one patient leaves the other patient untouched`() =
        runTest {
            a.documents.storeAll(listOf(DocumentSummary(id = "a-old", filename = "a-old.pdf")))
            b.documents.storeAll(listOf(DocumentSummary(id = "b-keep", filename = "b-keep.pdf")))

            a.documents.reconcileAll(emptyList())

            assertEquals(
                "a soft-deleted document is absent after reconcile",
                emptyList<String>(),
                a.documents
                    .observeAll()
                    .first()
                    .map { it.id },
            )
            assertEquals(
                listOf("b-keep"),
                b.documents
                    .observeAll()
                    .first()
                    .map { it.id },
            )
        }
}
