package ir.payashare.app

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Session.init(this)
        Session.wireEngines()
    }
}
