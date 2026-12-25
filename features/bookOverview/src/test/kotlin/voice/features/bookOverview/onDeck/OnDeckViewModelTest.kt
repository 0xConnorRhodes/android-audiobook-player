package voice.features.bookOverview.onDeck

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.repo.BookRepository
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.BookDownloader
import voice.core.sync.DownloadState
import voice.core.sync.OnDeckCatalog
import voice.core.sync.OnDeckNextQueue
import voice.core.sync.SyncConfig
import voice.core.sync.SyncSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A book the local library already holds (a copy from a folder picked
 * before the download flow existed, kept under the phone name with the
 * sequence prefix stripped) must show the downloaded row state, and
 * deleting that copy must bring Download back. Before the fix the
 * downloaded set only probed the download roots, so such a row kept
 * offering Download and a second download could start.
 */
@RunWith(RobolectricTestRunner::class)
class OnDeckViewModelTest {

  private class FakeSettings : SyncSettings {
    override val deviceName: StateFlow<String> = MutableStateFlow("test")
    override val couchUrl: StateFlow<String> = MutableStateFlow("")
    override val couchDbName: StateFlow<String> = MutableStateFlow("")
    override val couchUser: StateFlow<String> = MutableStateFlow("")
    override val couchPassword: StateFlow<String> = MutableStateFlow("")
    override val apiBaseUrl: StateFlow<String> = MutableStateFlow("http://127.0.0.1:9")
    override val apiKey: StateFlow<String> = MutableStateFlow("secret")
    override val diagnosticsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    override val useSdCard: StateFlow<Boolean> = MutableStateFlow(false)
    override fun syncConfigured(): Boolean = false
    override fun apiConfigured(): Boolean = true
    override fun setDeviceName(name: String) = Unit
    override fun setCouchUrl(url: String) = Unit
    override fun setCouchDbName(db: String) = Unit
    override fun setCouchUser(user: String) = Unit
    override fun setCouchPassword(password: String) = Unit
    override fun setApiBaseUrl(base: String) = Unit
    override fun setApiKey(key: String) = Unit
    override fun setDiagnosticsEnabled(enabled: Boolean) = Unit
    override fun setUseSdCard(enabled: Boolean) = Unit
  }

  /** The local library: an in-memory [BookRepository] over file URIs. */
  private class FakeBookRepository(
    books: List<Book>,
  ) : BookRepository {
    private val booksFlow = MutableStateFlow(books)

    /** Re-emits [books], as a library write (a position save, a scan) would. */
    fun setBooks(books: List<Book>) {
      booksFlow.value = books
    }

    override fun flow() = booksFlow
    override suspend fun all(): List<Book> = booksFlow.value
    override fun flow(id: BookId) = MutableStateFlow<Book?>(null)
    override suspend fun get(id: BookId): Book? = null
    override suspend fun updateBook(id: BookId, update: (voice.core.data.BookContent) -> voice.core.data.BookContent) = Unit
  }

  private lateinit var oldLibraryRoot: File
  private lateinit var catalog: OnDeckCatalog
  private lateinit var fakeBookRepository: FakeBookRepository
  private lateinit var downloader: BookDownloader

  private fun bookFile(folderName: String): File =
    File(oldLibraryRoot, folderName).apply { mkdirs() }.resolve("01.mp3").apply { writeBytes("audio".toByteArray()) }

  /** A local library book, identified the way the scanner does: by its folder URI. */
  private fun libraryBook(folderName: String, isActive: Boolean = true): Book {
    val book = mockk<Book>()
    val content = mockk<voice.core.data.BookContent>()
    every { content.isActive } returns isActive
    every { book.content } returns content
    every { book.id } returns BookId(
      // The scanner's ids are hierarchical file URIs with encoded spaces.
      android.net.Uri.parse(
        "file://" + File(oldLibraryRoot, folderName).absolutePath.replace(" ", "%20"),
      ),
    )
    return book
  }

  private fun respond(request: Request): Response {
    val body = if (request.url.encodedPath.startsWith("/audiobooks")) {
      """{"books":[
        {"folder_name":"Astral Prime","phone_name":"Astral Prime","title":"Astral Prime",
         "author":"Author","location":"server"},
        {"folder_name":"1 Area X","phone_name":"Area X","title":"Area X",
         "author":"Author","location":"server"}
      ]}"""
    } else {
      "{}"
    }
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(200)
      .message("test")
      .body(body.toResponseBody("application/json".toMediaType()))
      .build()
  }

  private fun viewModel(
    localBooks: List<Book>,
    onHideUntilGone: (BookId) -> Unit = { id -> File(id.toUri().path ?: "").deleteRecursively() },
  ): OnDeckViewModel {
    val client = OkHttpClient.Builder()
      .addInterceptor(Interceptor { chain -> respond(chain.request()) })
      .build()
    val settings = FakeSettings()
    val api = voice.core.sync.OnDeckApi(client, SyncConfig(settings))
    val dispatcherProvider = voice.core.common.DispatcherProvider()
    catalog = OnDeckCatalog(api, dispatcherProvider)
    val nextQueue = OnDeckNextQueue(
      writer = mockk<voice.core.sync.NextTagWriter>(relaxUnitFun = true),
      store = mockk {
        every { data } returns MutableStateFlow(emptyMap<String, Boolean>())
      },
      dispatcherProvider = dispatcherProvider,
    )
    val storage = voice.core.sync.BookStorage(RuntimeEnvironment.getApplication(), settings)
    downloader = BookDownloader(RuntimeEnvironment.getApplication(), api, storage)
    val mediaScanTrigger = mockk<MediaScanTrigger> {
      every { scan(any()) } just Runs
      every { hideUntilGone(any()) } answers { onHideUntilGone(firstArg()) }
    }
    val playerController = mockk<PlayerController> {
      every { pauseIfCurrentBook(any()) } just Runs
    }
    return OnDeckViewModel(
      api = api,
      catalog = catalog,
      nextQueue = nextQueue,
      downloader = downloader,
      bookRepository = FakeBookRepository(localBooks).also { fakeBookRepository = it },
      mediaScanTrigger = mediaScanTrigger,
      playerController = playerController,
      dispatcherProvider = dispatcherProvider,
    )
  }

  private fun settle(timeoutMs: Long = 10_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < deadline) {
      Thread.sleep(10)
    }
    assertTrue(condition(), "condition not met within $timeoutMs ms")
  }

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    oldLibraryRoot = java.nio.file.Files.createTempDirectory("old-library").toFile()
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
    oldLibraryRoot.deleteRecursively()
  }

  @Test
  fun `a book the local library holds before the download flow counts as downloaded`() = runTest {
    val viewModel = viewModel(
      localBooks = listOf(libraryBook("Astral Prime"), libraryBook("Area X")),
    )

    catalog.refreshNow()

    settle {
      viewModel.state.value.downloadedFolders == setOf("Astral Prime", "1 Area X")
    }
  }

  @Test
  fun `a book nowhere on this device stays downloadable`() = runTest {
    val viewModel = viewModel(localBooks = emptyList())

    catalog.refreshNow()

    settle { viewModel.state.value.books.isNotEmpty() }
    assertEquals(emptySet(), viewModel.state.value.downloadedFolders)
  }

  @Test
  fun `an inactive library entry does not count as downloaded`() = runTest {
    val viewModel = viewModel(
      localBooks = listOf(libraryBook("Astral Prime", isActive = false)),
    )

    catalog.refreshNow()

    settle { viewModel.state.value.books.isNotEmpty() }
    assertEquals(emptySet(), viewModel.state.value.downloadedFolders)
  }

  @Test
  fun `deleting the pre-flow copy returns the row to Download`() = runTest {
    val astralFile = bookFile("Astral Prime")
    val astralBook = libraryBook("Astral Prime")
    val viewModel = viewModel(
      localBooks = listOf(astralBook, libraryBook("Area X")),
      // hideUntilGone deletes the folder and marks the book inactive in
      // the library — the flow then emits the book without it.
      onHideUntilGone = { id ->
        File(id.toUri().path ?: "").deleteRecursively()
        every { astralBook.content } returns mockk {
          every { this@mockk.isActive } returns false
        }
      },
    )

    catalog.refreshNow()
    settle {
      viewModel.state.value.downloadedFolders == setOf("Astral Prime", "1 Area X")
    }

    viewModel.deleteLocal(viewModel.state.value.books.first { it.folderName == "Astral Prime" })
    settle { viewModel.state.value.downloadedFolders == setOf("1 Area X") }
    assertTrue(!astralFile.exists(), "the pre-flow folder is deleted")
  }

  /**
   * Selecting "# Next" must stay selected across every re-emission of
   * the flows the view state is rebuilt from. Before the fix the
   * selection lived inside that rebuilt object, so the next emission
   * of ANY input (a download progress tick, a library write, a catalog
   * refresh) reset it to false and the view jumped off the filter.
   */
  @Test
  fun `the next filter survives re-emissions of the state's inputs`() = runTest {
    val viewModel = viewModel(localBooks = emptyList())

    catalog.refreshNow()
    settle { viewModel.state.value.books.isNotEmpty() }

    viewModel.toggleNextFilter()
    assertTrue(viewModel.state.value.nextOnly)

    // A download progress tick.
    @Suppress("UNCHECKED_CAST")
    val downloadsFlow = downloader.downloads as MutableStateFlow<Map<String, DownloadState>>
    downloadsFlow.value = mapOf(
      "Astral Prime" to DownloadState(
        folderName = "Astral Prime",
        title = "Astral Prime",
        downloadedBytes = 5,
        totalBytes = 10,
      ),
    )
    assertTrue(viewModel.state.value.nextOnly, "filter lost on a download progress tick")
    assertEquals(1, viewModel.state.value.books.count { it.folderName == "Astral Prime" })

    // A library write.
    fakeBookRepository.setBooks(emptyList())
    assertTrue(viewModel.state.value.nextOnly, "filter lost on a library re-emission")

    // A catalog refresh.
    fakeBookRepository.setBooks(emptyList())
    catalog.refreshNow()
    settle { viewModel.state.value.books.isNotEmpty() }
    assertTrue(viewModel.state.value.nextOnly, "filter lost on a catalog refresh")

    // The user can still leave the filter.
    viewModel.toggleNextFilter()
    assertTrue(!viewModel.state.value.nextOnly)
  }
}
