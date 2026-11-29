package com.raulshma.grack.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.raulshma.grack.core.model.AppUpdateAction
import com.raulshma.kairn.android.AndroidUpdatePlatform
import com.raulshma.kairn.core.AppVersion
import com.raulshma.kairn.core.CheckTrigger
import com.raulshma.kairn.core.HttpsHostValidator
import com.raulshma.kairn.core.PackageFormat
import com.raulshma.kairn.core.PolicyConfig
import com.raulshma.kairn.core.ReleaseChannel
import com.raulshma.kairn.core.ReleaseInfo
import com.raulshma.kairn.core.ReleaseSource
import com.raulshma.kairn.core.SecurityConfig
import com.raulshma.kairn.core.StorageKeys
import com.raulshma.kairn.core.UpdateController
import com.raulshma.kairn.core.UpdateKit
import com.raulshma.kairn.core.UpdatePhase
import com.raulshma.kairn.core.assetMatcher
import com.raulshma.kairn.http.okhttp.FileArtifactStore
import com.raulshma.kairn.http.okhttp.OkHttpArtifactDownloader
import com.raulshma.kairn.http.okhttp.OkHttpHttpTransport
import com.raulshma.kairn.source.github.GitHubReleaseConfig
import com.raulshma.kairn.source.github.GitHubReleaseSource
import com.raulshma.kairn.storage.datastore.DataStoreUpdateStorage
import com.raulshma.kairn.storage.datastore.DataStoreWhatsNewStorage
import com.raulshma.kairn.whatsnew.MinimumSignificance
import com.raulshma.kairn.whatsnew.WhatsNewBundle
import com.raulshma.kairn.whatsnew.WhatsNewConfig
import com.raulshma.kairn.whatsnew.WhatsNewController
import com.raulshma.kairn.whatsnew.WhatsNewState
import com.raulshma.kairn.whatsnew.WhatsNewVersion
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Android host for Kairn's headless update controller and what's-new controller.
 *
 * All Kairn artifacts are Android/JVM-only, so this whole runtime lives in `androidApp`.
 * Shared code reaches it only through [AppUpdateAction] and the narrow bridge in `core:model`.
 */
class KairnAppRuntime private constructor(
    private val appContext: Context,
    private val source: ReleaseSource,
    val updates: UpdateController,
    val whatsNew: WhatsNewController,
    private val scope: CoroutineScope,
    val currentVersion: AppVersion,
    val versionName: String,
    val versionCode: Long,
    val installationId: String,
) {
    val updateState: StateFlow<UpdatePhase> = updates.state
    val whatsNewState: StateFlow<WhatsNewState> = whatsNew.state
    val whatsNewHistory: StateFlow<List<WhatsNewVersion>> = whatsNew.historyFlow

    private val locale: String = appContext.resources.configuration.locales[0].toLanguageTag()

    /** Restores cached state, fetches release notes, then schedules the startup check. */
    fun start() {
        scope.launch {
            updates.initialize()
            whatsNew.initialize()
            refreshWhatsNew()
            // Give the shell a moment to settle; never let this block app startup.
            delay(STARTUP_CHECK_DELAY_MS)
            updates.checkForUpdates(CheckTrigger.STARTUP)
        }
    }

    suspend fun refreshWhatsNew() {
        val releases = try {
            source.fetch(ReleaseChannel.ALL)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        whatsNew.refresh(currentVersion, releases, locale)
    }

    fun handle(action: AppUpdateAction) {
        when (action) {
            AppUpdateAction.CHECK_FOR_UPDATES -> scope.launch {
                updates.checkForUpdates(CheckTrigger.MANUAL)
                refreshWhatsNew()
            }
            AppUpdateAction.WHATS_NEW -> scope.launch { refreshWhatsNew() }
            AppUpdateAction.VIEW_RELEASES -> openReleaseHistory()
        }
    }

    private fun openReleaseHistory() {
        runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun checkForUpdates() {
        scope.launch { updates.checkForUpdates(CheckTrigger.MANUAL) }
    }

    fun download(release: ReleaseInfo) {
        scope.launch { updates.download(release) }
    }

    fun install() {
        scope.launch { updates.install() }
    }

    fun requestInstallPermission() {
        scope.launch { updates.requestInstallPermission() }
    }

    fun retry() {
        scope.launch { updates.retry() }
    }

    fun cancel() {
        updates.cancel()
    }

    fun snooze(release: ReleaseInfo) {
        scope.launch { updates.snooze(release) }
    }

    fun skip(release: ReleaseInfo) {
        scope.launch { updates.skip(release) }
    }

    fun markWhatsNewSeen(bundle: WhatsNewBundle) {
        scope.launch { whatsNew.markSeen(bundle) }
    }

    fun dismissWhatsNew(bundle: WhatsNewBundle) {
        scope.launch { whatsNew.dismiss(bundle) }
    }

    fun runWhatsNewAction(actionId: String) {
        val action = whatsNew.resolveAction(actionId) ?: return
        scope.launch { action.callback() }
    }

    companion object {
        private const val STARTUP_CHECK_DELAY_MS = 1_200L
        private const val RELEASES_URL = "https://github.com/raulshma/grack/releases"

        fun create(context: Context, scope: CoroutineScope): KairnAppRuntime {
            val appContext = context.applicationContext
            val stateDirectory = File(appContext.filesDir, "kairn-state")
            val storage = DataStoreUpdateStorage.create(stateDirectory, scope)
            val whatsNewStorage = DataStoreWhatsNewStorage.create(stateDirectory, scope)

            val security = SecurityConfig()
            val validator = HttpsHostValidator(security.allowedDownloadHosts + "api.github.com")
            val http = OkHttpHttpTransport(validator, security.maxMetadataBytes)
            // Every published GRack release is a prerelease with a plain 0.x tag, so use
            // Kairn's ALL channel rather than the alpha/beta naming conventions.
            val source = GitHubReleaseSource(
                owner = "raulshma",
                repository = "grack",
                http = http,
                security = security,
                config = GitHubReleaseConfig(userAgent = "GRack-Update"),
                storage = storage,
            )
            val artifactStore = FileArtifactStore(File(appContext.filesDir, "kairn-artifacts"), security)
            val platform = AndroidUpdatePlatform(appContext, appContext.packageName, artifactStore = artifactStore)

            val installed = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                installed.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                installed.versionCode.toLong()
            }
            val versionName = installed.versionName ?: versionCode.toString()
            val currentVersion = AppVersion.parse(versionName, versionCode)
            val installationId = runBlocking { readOrCreateInstallationId(storage) }

            val updates = UpdateKit.create {
                this.currentVersion = currentVersion
                this.versionCode = versionCode
                this.installationId = installationId
                this.source = source
                this.http = http
                this.storage = storage
                this.platform = platform
                this.artifactStore = artifactStore
                this.downloader = OkHttpArtifactDownloader(http, artifactStore, security)
                this.security = security
                this.urlValidator = validator
                this.validatorTag = "grack-github-v1"
                this.matcher = assetMatcher {
                    preferFormat(PackageFormat.APK)
                    abiPreference(Build.SUPPORTED_ABIS.toList())
                }
                this.supportedAbis = Build.SUPPORTED_ABIS.toList()
                this.policyConfig = PolicyConfig(channel = ReleaseChannel.ALL)
                this.locale = appContext.resources.configuration.locales[0].toLanguageTag()
                this.scope = scope
            }
            val whatsNew = WhatsNewController(
                storage = whatsNewStorage,
                config = WhatsNewConfig(
                    minimumSignificance = MinimumSignificance.PATCH,
                    includePrereleases = true,
                    silentFirstInstall = true,
                ),
            )
            return KairnAppRuntime(
                appContext = appContext,
                source = source,
                updates = updates,
                whatsNew = whatsNew,
                scope = scope,
                currentVersion = currentVersion,
                versionName = versionName,
                versionCode = versionCode,
                installationId = installationId,
            )
        }

        private suspend fun readOrCreateInstallationId(storage: DataStoreUpdateStorage): String {
            val existing = storage.read()[StorageKeys.INSTALLATION_ID]
            if (existing != null) return existing
            return storage.transaction { snapshot ->
                val generated = snapshot[StorageKeys.INSTALLATION_ID] ?: UUID.randomUUID().toString()
                snapshot.with(StorageKeys.INSTALLATION_ID, generated) to generated
            }
        }
    }
}
