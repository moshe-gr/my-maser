package com.example.mymaser.mailbox

import com.example.mymaser.document.string
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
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

    /** Those the keystore doesn't open now. */
    val locked = mutableSetOf<String>()

    /** What asking for something, collecting or cancelling comes to, once each. */
    val problems = ArrayDeque<MailboxProblem>()

    /** Asking for something takes until this is completed. */
    var answer: CompletableDeferred<Unit>? = null

    /** Settling something takes until this is completed. */
    var settling: CompletableDeferred<Unit>? = null

    /** What happens elsewhere while something is settled, once. */
    var meanwhile: (suspend () -> Unit)? = null

    /** How often each was opened. */
    val opens = mutableMapOf<String, Int>()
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

    override suspend fun collect() = Collected(0, problems.removeFirstOrNull())

    override suspend fun open(item: WaitingItem): OpenedItem? {
        opens.merge(item.id, 1, Int::plus)
        return opened[item.id].takeIf {
            item.id !in locked && items.value.orEmpty().any { it.id == item.id }
        }
    }

    override val deciding = Mutex()

    override suspend fun settle(ids: Collection<String>) {
        settling?.await()
        settled += items.value!!.filter { it.id in ids }.associateBy { it.id }
        items.value = items.value!!.filterNot { it.id in ids }
        meanwhile?.let {
            meanwhile = null
            it()
        }
    }

    override suspend fun bringBack(ids: Collection<String>) {
        val back = ids.mapNotNull(settled::remove)
        items.value = (items.value!! + back).sortedBy { it.envelope.at }
    }

    override suspend fun ask(id: String, question: MuseQuestion): MailboxProblem? {
        asked += id to question
        answer?.await()
        problems.removeFirstOrNull()?.let { return it }
        requests.value = requests.value!! + MuseRequest(id, question, at = 1)
        return null
    }

    override suspend fun cancel(request: MuseRequest): MailboxProblem? {
        problems.removeFirstOrNull()?.let { return it }
        requests.value = requests.value!! - request
        return null
    }
}
