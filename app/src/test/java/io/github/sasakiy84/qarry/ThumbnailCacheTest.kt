package io.github.sasakiy84.qarry

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailCacheTest {
    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun readsTheExistingCoilDiskCacheAndSkipsTheTransportOnAMiss() {
        val context = RuntimeEnvironment.getApplication()
        val directory = Files.createTempDirectory("thumbnail-cache-test").toFile()
        val cache = DiskCache.Builder().directory(directory).maxSizeBytes(1024 * 1024L).build()
        val networkRequests = AtomicInteger()
        val regular = ImageLoader.Builder(context).diskCache(cache)
            .callFactory { Call.Factory { networkRequests.incrementAndGet(); error("Unexpected image request") } }
            .build()
        val cached = regular.cachedThumbnailsOnly()
        val address = "https://publisher.example/thumbnail.png"
        try {
            assertSame(regular.diskCache, cached.diskCache)
            val image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            val png = ByteArrayOutputStream().apply { check(image.compress(Bitmap.CompressFormat.PNG, 100, this)) }.toByteArray()
            image.recycle()
            val entry = checkNotNull(cache.openEditor(address))
            cache.fileSystem.write(entry.metadata) {}
            cache.fileSystem.write(entry.data) { write(png) }
            entry.commit()

            val load = FutureTask {
                runBlocking {
                    fun request(url: String) = ImageRequest.Builder(context).data(url).size(8).allowHardware(false).build()
                    cached.execute(request(address)) to cached.execute(request("https://publisher.example/uncached.png"))
                }
            }
            Thread(load).start()
            try {
                repeat(200) {
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                    if (load.isDone) {
                        val (hit, miss) = load.get()
                        assertEquals(DataSource.DISK, (hit as SuccessResult).dataSource)
                        assertTrue(miss is ErrorResult)
                        assertEquals(0, networkRequests.get())
                        return
                    }
                    Thread.sleep(10)
                }
                fail("Thumbnail requests did not complete")
            } finally {
                load.cancel(true)
            }
        } finally {
            cached.shutdown()
            regular.shutdown()
            directory.deleteRecursively()
        }
    }
}
