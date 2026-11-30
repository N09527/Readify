package eu.kanade.tachiyomi.source.online

import android.net.Uri
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable

@Suppress("DEPRECATION")
abstract class DelegatedHttpSource(val delegate: HttpSource) : HttpSource() {

    override fun popularMangaRequest(page: Int) =
        throw UnsupportedOperationException("Should never be called!")

    override fun popularMangaParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList) =
        throw UnsupportedOperationException("Should never be called!")

    override fun searchMangaParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun latestUpdatesRequest(page: Int) =
        throw UnsupportedOperationException("Should never be called!")

    override fun latestUpdatesParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun mangaDetailsParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun chapterListParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun chapterPageParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun pageListParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    override fun imageUrlParse(response: Response) =
        throw UnsupportedOperationException("Should never be called!")

    abstract val domainName: String

    override val baseUrl get() = delegate.baseUrl
    override val headers get() = delegate.headers
    override val supportsLatest get() = delegate.supportsLatest
    final override val name get() = delegate.name
    override val id get() = delegate.id
    final override val client get() = delegate.client

    open val baseHttpClient: OkHttpClient? = null
    open val networkHttpClient: OkHttpClient get() = network.client

    override fun toString() = delegate.toString()

    override fun fetchPopularManga(page: Int): Observable<MangasPage> {
        ensureDelegateCompatible()
        return delegate.fetchPopularManga(page)
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        ensureDelegateCompatible()
        return delegate.getPopularManga(page)
    }

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> {
        ensureDelegateCompatible()
        return delegate.fetchSearchManga(page, query, filters)
    }

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        ensureDelegateCompatible()
        return delegate.getSearchManga(page, query, filters)
    }

    override fun fetchLatestUpdates(page: Int): Observable<MangasPage> {
        ensureDelegateCompatible()
        return delegate.fetchLatestUpdates(page)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        ensureDelegateCompatible()
        return delegate.getLatestUpdates(page)
    }

    override fun fetchMangaDetails(manga: SManga): Observable<SManga> {
        ensureDelegateCompatible()
        return delegate.fetchMangaDetails(manga)
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        ensureDelegateCompatible()
        return delegate.getMangaUpdate(manga, chapters, fetchDetails, fetchChapters)
    }

    override fun mangaDetailsRequest(manga: SManga): Request {
        ensureDelegateCompatible()
        return delegate.mangaDetailsRequest(manga)
    }

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> {
        ensureDelegateCompatible()
        return delegate.fetchChapterList(manga)
    }

    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> {
        ensureDelegateCompatible()
        return delegate.fetchPageList(chapter)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        ensureDelegateCompatible()
        return delegate.getPageList(chapter)
    }

    override fun fetchImageUrl(page: Page): Observable<String> {
        ensureDelegateCompatible()
        return delegate.fetchImageUrl(page)
    }

    override suspend fun getImageUrl(page: Page): String {
        ensureDelegateCompatible()
        return delegate.getImageUrl(page)
    }

    override suspend fun getImage(page: Page): Response {
        ensureDelegateCompatible()
        return delegate.getImage(page)
    }

    override fun getMangaUrl(manga: SManga): String {
        ensureDelegateCompatible()
        return delegate.getMangaUrl(manga)
    }

    override fun getChapterUrl(chapter: SChapter): String {
        ensureDelegateCompatible()
        return delegate.getChapterUrl(chapter)
    }

    override fun prepareNewChapter(chapter: SChapter, manga: SManga) {
        ensureDelegateCompatible()
        return delegate.prepareNewChapter(chapter, manga)
    }

    override fun getFilterList() = delegate.getFilterList()

    abstract fun canOpenUrl(uri: Uri): Boolean
    abstract fun chapterUrl(uri: Uri): String?
    open fun pageNumber(uri: Uri): Int? = uri.pathSegments.lastOrNull()?.toIntOrNull()
    abstract suspend fun fetchMangaFromChapterUrl(uri: Uri): Triple<SChapter, SManga, List<SChapter>>?

    open suspend fun getMangaUpdateByUrl(
        url: String,
        chapters: List<SChapter> = emptyList(),
        fetchDetails: Boolean = true,
        fetchChapters: Boolean = true,
    ): SMangaUpdate {
        val manga = SManga.create().apply {
            this.url = url
            this.title = ""
        }
        return delegate.getMangaUpdate(manga, chapters, fetchDetails, fetchChapters)
    }

    @Deprecated("Use getMangaUpdateByUrl instead", ReplaceWith("getMangaUpdateByUrl(url)"))
    open suspend fun getMangaDetailsByUrl(url: String): SManga {
        return getMangaUpdateByUrl(url, fetchDetails = true, fetchChapters = false).manga
    }

    @Deprecated("Use getMangaUpdateByUrl instead", ReplaceWith("getMangaUpdateByUrl(url)"))
    open suspend fun getChapterListByUrl(url: String): List<SChapter> {
        return getMangaUpdateByUrl(url, fetchDetails = false, fetchChapters = true).chapters
    }

    protected open fun ensureDelegateCompatible() {
        if (versionId != delegate.versionId || lang != delegate.lang) {
            throw IncompatibleDelegateException(
                "Delegate source is not compatible (" +
                    "versionId: $versionId <=> ${delegate.versionId}, lang: $lang <=> ${delegate.lang})!",
            )
        }
    }

    class IncompatibleDelegateException(message: String) : RuntimeException(message)

    init {
        delegate.bindDelegate(this)
    }
}
