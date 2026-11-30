package com.anddesign.vectorviewer

import android.app.Application
import com.anddesign.vectorviewer.data.OneDrive
import com.anddesign.vectorviewer.data.NetworkShares
import com.anddesign.vectorviewer.data.Repos
import com.anddesign.vectorviewer.util.CrashLog

class VectorViewerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Repos.init(this)
        OneDrive.init(this)
        NetworkShares.init(this)
    }
}
