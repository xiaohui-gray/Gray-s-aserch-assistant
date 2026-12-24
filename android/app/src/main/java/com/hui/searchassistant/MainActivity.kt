package com.hui.searchassistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hui.searchassistant.ui.MainViewModel
import com.hui.searchassistant.ui.nav.AppNav
import com.hui.searchassistant.ui.theme.HuiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            HuiTheme {
                AppNav(vm)
            }
        }
    }
}
