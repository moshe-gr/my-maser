package com.example.mymaser.mailbox

import com.example.mymaser.document.string
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject

/** The user's mailbox in memory, with what a test puts in it. */
internal class FakeMuse : MuseItems {
    override val status = MutableStateFlow<MailboxStatus?>(
        MailboxStatus.Connected("https://a.b", hasNewMuseKey = false)
    )
    override val items = MutableStateFlow<List<WaitingItem>?>(emptyList())
    override val requests = MutableStateFlow<List<MuseRequest>?>(emptyList())
    private val opened = mutableMapOf<String, OpenedItem>()
    private val settled = mutableMapOf<String, WaitingItem>()

    /** What asking for something comes to, once each. */
    val problems = ArrayDeque<MailboxProblem>()
    val asked = mutableListOf<Pair<String, MuseQuestion>>()

    fun add(item: OpenedItem): String {
        val id = UUID.randomUUID().toString()
        val kind = if (item is OpenedItem.File) ItemKind.File else ItemKind.Document
        opened[id] = item
        val at = items.value!!.size + 1L
        items.value = items.value!! + WaitingItem(Envelope(id, id, at, kind), 100, requestId = null)
        return id
    }

    /** One that the mailbox took. */
    fun add(document: String): String = add(
        OpenedItem.Document(
            """{"format":"my-maser","version":1,"document":$document}""".encodeToByteArray()
        )
    )

    fun add(document: JsonObject): String {
        checkNotNull(document.string("type"))
        return add(document.toString())
    }

    override suspend fun collect() = Collected(0)

    override suspend fun open(item: WaitingItem): OpenedItem? =
        opened[item.id].takeIf { items.value.orEmpty().any { it.id == item.id } }

    override suspend fun settle(ids: Collection<String>) {
        settled += items.value!!.filter { it.id in ids }.associateBy { it.id }
        items.value = items.value!!.filterNot { it.id in ids }
    }

    override suspend fun bringBack(ids: Collection<String>) {
        val back = ids.mapNotNull(settled::remove)
        items.value = (items.value!! + back).sortedBy { it.envelope.at }
    }

    override suspend fun ask(id: String, question: MuseQuestion): MailboxProblem? {
        asked += id to question
        problems.removeFirstOrNull()?.let { return it }
        requests.value = requests.value!! + MuseRequest(id, question, at = 1)
        return null
    }

    override suspend fun cancel(request: MuseRequest): MailboxProblem? {
        requests.value = requests.value!! - request
        return null
    }
}
