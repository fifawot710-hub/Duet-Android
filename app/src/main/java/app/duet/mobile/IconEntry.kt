package app.duet.mobile

import android.app.Activity
import android.content.Intent
import android.os.Bundle

// Some launchers finish the task rooted at an alias when it gets disabled.
// Never forward extras, URI grants or flags supplied by the caller.
class IconEntry : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
        finish()
    }
}
