package com.sbmedia.muserooms

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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