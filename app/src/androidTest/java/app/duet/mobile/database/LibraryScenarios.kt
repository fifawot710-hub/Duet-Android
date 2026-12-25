package app.duet.mobile.database

import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.matching
import app.duet.mobile.core.weave

/** Three phases can also run in separate processes in the no-network test APK. */
internal class LibraryScenarios(private val dao: LibraryDao) {
    private val first = requireNotNull(LibraryOwner.from(Source.YANDEX, "fixture-1"))
    private val second = requireNotNull(LibraryOwner.from(Source.YANDEX, "fixture-2"))
    private val other = requireNotNull(LibraryOwner.from(Source.VK, "fixture-1"))
    private val ya = List(1328) { i ->
        Track(Source.YANDEX, "${4000-i}", "Тест $i", "Синий", i * 1000L, "${i+1}")
    }
    private val vk = List(2043) { i ->
        Track(Source.VK, "-8_${i+1}", "Тест $i", "Синий", i * 1000L)
    }

    fun seed() {
        check(dao.read(first) == null)
        dao.replace(first, ya)
        dao.replace(other, vk)
        check(dao.read(second) == null)
        dao.replace(second, ya.take(1).map { it.copy(title = "Второй аккаунт") })
    }

    suspend fun reopen() {
        val a = requireNotNull(dao.read(first))
        val b = requireNotNull(dao.read(other))
        check(a == ya && b == vk)
        val mixed = weave(a, b)
        check(mixed.size == 3371 && mixed.first() == ya.first() && mixed.last() == vk.last())
        check(mixed.map { it.key }.distinct().size == mixed.size)
        check(mixed.matching(Source.VK, "синий 2042") == listOf(vk.last()))
        check(dao.read(second)?.single()?.title == "Второй аккаунт")
        val results = mutableListOf<LibraryPart>()
        LibraryRepository(dao).refresh(Source.YANDEX, first, null,
            fetch = { error("simulated failure") }, show = { results.add(it) })
        check(results.first().tracks == ya && results.last().issue == LibraryIssue.NETWORK)
        check(results.last().tracks == ya)

        // Duplicate primary key fails after DELETE + insertion of the new parent.
        check(runCatching { dao.replace(first, listOf(ya[10], ya[10])) }.isFailure)
        check(dao.read(first) == ya)
        dao.replace(second, emptyList())
        dao.replace(other, vk.takeLast(4).reversed())
    }

    fun verify() {
        check(dao.read(first) == ya)
        check(dao.read(second) == emptyList<Track>())
        check(dao.read(other) == vk.takeLast(4).reversed())
    }
}
