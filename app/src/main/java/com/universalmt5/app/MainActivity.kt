package com.universalmt5.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmt5.app.ui.UniversalMt5Root
import com.universalmt5.app.ui.theme.UniversalMt5Theme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as UniversalMt5App).container
        setContent {
            val user by container.session.user.collectAsStateWithLifecycle()
            UniversalMt5Theme {
                UniversalMt5Root(container = container, user = user)
            }
        }
    }
}
