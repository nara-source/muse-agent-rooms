package com.sbmedia.muserooms

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sbmedia.muserooms.ui.AccountsScreen
import com.sbmedia.muserooms.ui.ChatScreen
import com.sbmedia.muserooms.ui.MuseAgentRoomsTheme
import com.sbmedia.muserooms.ui.RoomsScreen
import com.sbmedia.muserooms.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // The relay foreground service still runs without it; the
            // notification is simply not shown.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The relay runs as a foreground service (Android 13+ needs the
        // runtime POST_NOTIFICATIONS permission for its notification).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val store = Store(this)
        setContent {
            MuseAgentRoomsTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = "accounts") {
                    composable("accounts") {
                        AccountsScreen(
                            store = store,
                            onOpenRooms = { nav.navigate("rooms") },
                            onOpenSettings = { nav.navigate("settings") },
                        )
                    }
                    composable("rooms") {
                        RoomsScreen(
                            store = store,
                            onOpenChat = { room -> nav.navigate("chat/${room.id}") },
                            onOpenAccounts = { nav.navigate("accounts") },
                            onOpenSettings = { nav.navigate("settings") },
                        )
                    }
                    composable(
                        route = "chat/{roomId}",
                        arguments = listOf(navArgument("roomId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val roomId = backStackEntry.arguments?.getString("roomId") ?: ""
                        ChatScreen(
                            store = store,
                            roomId = roomId,
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("settings") {
                        SettingsScreen(
                            store = store,
                            onBack = { nav.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}
