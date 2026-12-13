package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R

private const val CREATOR_GITHUB_URL = "https://github.com/shubhvish22"
private const val REPOSITORY_GITHUB_URL = "https://github.com/shubhvish22/Neckband_Guard"

@Composable
fun AboutScreen(modifier: Modifier = Modifier) {
  val context = LocalContext.current

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(22.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_bluetooth_guard_fg_asset),
            contentDescription = "Bluetooth Guard app emblem",
            modifier = Modifier.size(76.dp).clip(MaterialTheme.shapes.large),
          )
          Spacer(modifier = Modifier.height(14.dp))
          Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.primaryContainer,
          ) {
            Text(
              text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
          }
          Spacer(modifier = Modifier.height(12.dp))
          Text(
            text =
              "Helps stop your neckband or wireless earbuds from draining battery or playing loud sound if they connect by mistake in your pocket, bag, or while you fall asleep.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
    }

    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("Created By", style = MaterialTheme.typography.titleMedium)

          Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.primaryContainer,
              modifier = Modifier.size(44.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(10.dp),
              )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
              Text(
                text = stringResource(R.string.creator_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("creator_name_text"),
              )
              Text(
                text = "App Creator · @shubhvish22",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Text(
            text =
              "Bluetooth Guard is free, open-source, and has zero ads. Visit GitHub to share feedback or check for updates.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            FilledTonalButton(
              onClick = {
                val intent =
                  Intent(Intent.ACTION_VIEW, Uri.parse(CREATOR_GITHUB_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
              },
              modifier = Modifier.weight(1f).height(48.dp).testTag("support_creator_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.FavoriteBorder,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Creator")
            }

            FilledTonalButton(
              onClick = {
                val intent =
                  Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY_GITHUB_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
              },
              modifier = Modifier.weight(1f).height(48.dp).testTag("source_code_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Code,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("GitHub")
            }
          }
        }
      }
    }

    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("How It Works & Your Privacy", style = MaterialTheme.typography.titleMedium)

          InfoPointRow(
            icon = Icons.Filled.Shield,
            title = "Catches Pocket & Sleep Mistakes",
            description =
              "Checks if your phone is locked, covered in a pocket, or left sitting idle before ringing—and stays quiet during calls, music, or Quiet Hours.",
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          InfoPointRow(
            icon = Icons.Filled.TouchApp,
            title = "Ignores Accidental Bumps",
            description =
              "Tells real scrolling or tapping apart from quick accidental taps and pocket bumps—without using motion sensors.",
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          InfoPointRow(
            icon = Icons.Filled.BatteryChargingFull,
            title = "Easy on Your Battery",
            description =
              "Waits quietly for Bluetooth signals instead of constantly checking in the background, so your phone battery stays healthy.",
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          InfoPointRow(
            icon = Icons.Filled.Lock,
            title = "100% Private on Your Phone",
            description =
              "No ads, no tracking, no sign-in, and no internet access. Your device list and optional app-usage checks never leave your phone.",
          )
        }
      }
    }
  }
}

@Composable
private fun InfoPointRow(icon: ImageVector, title: String, description: String) {
  Row(verticalAlignment = Alignment.Top) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(top = 2.dp).size(20.dp),
    )
    Spacer(modifier = Modifier.width(12.dp))
    Column {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
