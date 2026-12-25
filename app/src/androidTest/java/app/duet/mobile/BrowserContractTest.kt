package app.duet.mobile

import android.content.ComponentName
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.PlaybackState
import android.media.session.MediaController
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opt-in test: connect as Duet, no playback, no account or track data in logs. */
class BrowserContractTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    @Test fun checkPublicMediaServices() {
        for (pkg in listOf("re.sova.five")) {
            val service = context.packageManager.resolveService(
                Intent("android.media.browse.MediaBrowserService").setPackage(pkg),0
            )?.serviceInfo
            if (service == null || !service.exported) {
                Log.i("DuetContract","$pkg not visible")
                continue
            }
            val ready = CountDownLatch(1)
            lateinit var browser: MediaBrowser
            var result = "timeout"
            fun done(status:String) { result=status;ready.countDown() }
            instrumentation.runOnMainSync {
                val callback = object: MediaBrowser.ConnectionCallback() {
                    override fun onConnectionFailed() = done("not connected")
                    override fun onConnectionSuspended() = done("suspended")
                    override fun onConnected() {
                        val ctl = MediaController(context,browser.sessionToken)
                        val actions = ctl.playbackState?.actions ?: 0L
                        val byId = actions and PlaybackState.ACTION_PLAY_FROM_MEDIA_ID != 0L
                        val byUri = actions and PlaybackState.ACTION_PLAY_FROM_URI != 0L
                        result="connected id=$byId uri=$byUri no-list"
                        Log.i("DuetContract","known=${ctl.playbackState != null} flags=${ctl.flags} actionMask=$actions")
                        browser.subscribe(browser.root,object:MediaBrowser.SubscriptionCallback() {
                            override fun onChildrenLoaded(parentId:String, children:List<MediaBrowser.MediaItem>) {
                                done("connected id=$byId uri=$byUri rootCount=${children.size}")
                            }
                            override fun onError(parentId:String) = done("connected id=$byId uri=$byUri no root data")
                        })
                    }
                }
                browser = MediaBrowser(context,ComponentName(pkg,service.name),callback,null)
                try { browser.connect() } catch (_:SecurityException) { done("permission denied") }
            }
            ready.await(7,TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                browser.disconnect()
                Log.i("DuetContract","$pkg $result")
            }
        }
    }
}
