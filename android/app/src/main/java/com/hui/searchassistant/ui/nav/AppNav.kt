package com.hui.searchassistant.ui.nav

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.hui.searchassistant.model.GuardState
import com.hui.searchassistant.ui.MainViewModel
import com.hui.searchassistant.ui.common.fmtClock
import com.hui.searchassistant.ui.player.PlayerScreen
import com.hui.searchassistant.ui.results.ResultsScreen
import com.hui.searchassistant.ui.search.SearchScreen
import com.hui.searchassistant.ui.settings.LoginScreen
import com.hui.searchassistant.ui.settings.SettingsScreen
import androidx.compose.foundation.background
import kotlinx.coroutines.delay
import com.hui.searchassistant.ui.theme.Bg

@Composable
fun AppNav(vm: MainViewModel) {
    val nav = rememberNavController()
    val guard by vm.guard.collectAsStateWithLifecycle()
    var reason by remember { mutableStateOf("") }
    var handledDeadline by remember { mutableLongStateOf(0L) }
    var remindedDeadline by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current

    // 每秒刷新剩余时间（守卫状态本身不随时间变化）
    var remaining by remember(guard) { mutableLongStateOf(guard.remainingMs) }
    LaunchedEffect(guard) {
        while (true) {
            remaining = guard.remainingMs
            delay(1000)
        }
    }

    // 剩 5 分钟提醒
    LaunchedEffect(remaining) {
        if (guard.active && remaining in 1..GuardState.REMIND_BEFORE_MS && remindedDeadline != guard.deadline && remaining > 0) {
            remindedDeadline = guard.deadline
            android.widget.Toast.makeText(context, "还剩 ${fmtClock(remaining)}，准备收尾吧", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    Surface(Modifier.fillMaxSize(), color = Bg, contentColor = com.hui.searchassistant.ui.theme.Text) {
        NavHost(navController = nav, startDestination = "search") {
            composable("search") {
                SearchScreen(
                    vm = vm,
                    remainingMs = remaining,
                    guardActive = guard.active,
                    onResults = { nav.navigate("results") },
                    onSettings = { nav.navigate("settings") }
                )
            }
            composable("results") {
                ResultsScreen(
                    vm = vm,
                    onBack = { nav.popBackStack() },
                    onSettings = { nav.navigate("settings") },
                    onOpen = { url -> nav.navigate("player?url=" + Uri.encode(url)) },
                    onChallenge = { nav.navigate("challenge") }
                )
            }
            composable("player?url={url}", arguments = listOf(navArgument("url") { type = NavType.StringType })) { entry ->
                val url = Uri.decode(entry.arguments?.getString("url") ?: "")
                PlayerScreen(url = url, onBack = { nav.popBackStack() }, onSettings = { nav.navigate("settings") })
            }
            composable("settings") {
                SettingsScreen(onBack = { nav.popBackStack() }, onLogin = { nav.navigate("login") })
            }
            composable("login") {
                LoginScreen(onClose = { nav.popBackStack() })
            }
            composable("challenge") {
                com.hui.searchassistant.ui.ChallengeScreen(
                    vm = vm,
                    onDone = {
                        nav.popBackStack()
                        vm.clearChallenge()
                        vm.runSearch()
                    }
                )
            }
        }

        // 到点弹窗
        if (guard.active && remaining <= 0L && handledDeadline != guard.deadline) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("时间到了") },
                text = {
                    androidx.compose.foundation.layout.Column {
                        Text("本次学习预算已用完。目标完成了吗？")
                        if (!guard.hardStop) {
                            OutlinedTextField(
                                value = reason,
                                onValueChange = { reason = it },
                                label = { Text("延长 10 分钟的理由（可选）") },
                                modifier = Modifier.padding(top = 8.dp),
                                singleLine = true
                            )
                        } else {
                            Text("已延长 2 次，本次不能再延长。", modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                },
                confirmButton = {
                    if (!guard.hardStop) {
                        TextButton(onClick = {
                            handledDeadline = guard.deadline
                            reason = ""
                            vm.extendGuard()
                        }) { Text("延长 10 分钟（剩 ${GuardState.MAX_EXTENDS - guard.extends} 次）") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        handledDeadline = guard.deadline
                        vm.endGuard()
                        nav.navigate("search") { popUpTo("search") { inclusive = true } }
                    }) { Text("结束学习") }
                }
            )
        }
    }
}
