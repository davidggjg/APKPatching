package io.github.davidggjg.patchwork.engine

import com.android.tools.smali.dexlib2.iface.Method

/**
 * A library of a known maker inside an app.
 *
 * @param entrances The methods that set it to work, which are made to do nothing. They are the ones
 *   apps call, so they keep their names where everything else gets scrambled.
 * @param flags What the maker lets an app declare in its manifest to turn it off.
 */
internal class Sdk(
    val title: String,
    val packages: List<String>,
    private val entrances: Set<String>,
    val flags: Map<String, String> = emptyMap(),
    private val only: Regex? = null,
    private val except: Regex? = null
) {
    fun owns(type: String) = packages.any { type.startsWith(it) }

    fun isEntrance(method: Method): Boolean {
        val type = method.definingClass
        return method.name in entrances && method.implementation != null && method.returnType in QUIET &&
            only?.containsMatchIn(type) != false && except?.containsMatchIn(type) != true
    }

    companion object {
        /** What can be answered without having done anything. */
        val QUIET = setOf("V", "Z")
    }
}

internal object Sdks {
    // Ads that are watched for a reward are asked for, and without them the reward would be gone too
    private const val REWARD = "reward|incentivized"

    private fun ads(title: String, vararg packages: String, entrances: Set<String> = setOf("loadAd", "loadAds"), except: String? = null) =
        Sdk(title, packages.map { "L$it/" }, entrances, except = Regex(listOfNotNull(REWARD, except).joinToString("|"), RegexOption.IGNORE_CASE))

    // Some networks load every kind of ad through one method. That one is left alone, for the sake of rewards
    val ads = listOf(
        ads(
            "Google AdMob", "com/google/android/gms/ads", "com/google/android/libraries/ads", entrances = setOf("loadAd", "loadAds", "load"),
            except = "/internal/|/mediation/"
        ),
        ads("AppLovin", "com/applovin/mediation/ads", "com/applovin/mediation/nativeAds", "com/applovin/adview", entrances = setOf("loadAd", "loadNextAd")),
        ads("Unity Ads", "com/unity3d/ads", "com/unity3d/services/banners", "com/unity3d/mediation", entrances = setOf("load", "loadAd"), except = "^Lcom/unity3d/ads/"),
        ads("ironSource", "com/ironsource/mediationsdk", entrances = setOf("loadInterstitial", "loadBanner", "loadISDemandOnlyInterstitial")),
        ads("Meta Audience Network", "com/facebook/ads"),
        ads("Vungle", "com/vungle", entrances = setOf("load", "loadBanner"), except = "/Base\\w*Ad;|/internal/"),
        ads("Chartboost", "com/chartboost/sdk/ads", entrances = setOf("cache")),
        ads("InMobi", "com/inmobi/ads", entrances = setOf("load"), except = "/InMobiInterstitial;|/controllers/"),
        ads("Pangle", "com/bytedance/sdk/openadsdk"),
        ads("Mintegral", "com/mbridge/msdk", entrances = setOf("load", "loadFromBid")),
        ads("Start.io", "com/startapp/sdk", entrances = setOf("loadAd"), except = "/adsbase/"),
        ads("Yandex Ads", "com/yandex/mobile/ads"),
        ads("AdColony", "com/adcolony/sdk", entrances = setOf("requestAdView")),
        ads("Amazon Ads", "com/amazon/device/ads"),
        ads("Criteo", "com/criteo/publisher"),
        ads("Smaato", "com/smaato/sdk"),
        ads("Appodeal", "com/appodeal/ads", entrances = emptySet()),
        ads("Huawei Ads", "com/huawei/hms/ads"),
        ads("Taboola", "com/taboola/android", entrances = setOf("fetchContent", "fetchRecommendations"))
    )

    private fun tracker(title: String, vararg packages: String, entrances: Set<String>, flags: Map<String, String> = emptyMap(), only: Regex? = null) =
        Sdk(title, packages.map { "L$it/" }, entrances, flags, only)

    val trackers = listOf(
        tracker(
            "Google Analytics", "com/google/firebase/analytics", "com/google/android/gms/measurement", "com/google/android/gms/analytics",
            entrances = setOf("logEvent", "send"), only = Regex("/FirebaseAnalytics;|/gms/analytics/Tracker;"),
            flags = mapOf(
                "firebase_analytics_collection_deactivated" to "true", "google_analytics_adid_collection_enabled" to "false",
                "google_analytics_ssaid_collection_enabled" to "false"
            )
        ),
        tracker("Firebase Crashlytics", "com/google/firebase/crashlytics", entrances = emptySet(), flags = mapOf("firebase_crashlytics_collection_enabled" to "false")),
        tracker("Firebase Performance", "com/google/firebase/perf", entrances = emptySet(), flags = mapOf("firebase_performance_collection_deactivated" to "true")),
        tracker(
            "Meta App Events", "com/facebook/appevents", entrances = setOf("logEvent", "logPurchase"), only = Regex("/AppEventsLogger;"),
            flags = mapOf("com.facebook.sdk.AutoLogAppEventsEnabled" to "false", "com.facebook.sdk.AdvertiserIDCollectionEnabled" to "false")
        ),
        tracker("AppsFlyer", "com/appsflyer", entrances = setOf("start", "logEvent", "startTracking", "trackEvent"), only = Regex("AppsFlyer|/internal/")),
        tracker("Adjust", "com/adjust/sdk", entrances = setOf("trackEvent", "trackAdRevenue", "initSdk"), only = Regex("/Adjust;")),
        tracker("Mixpanel", "com/mixpanel/android", entrances = setOf("track", "trackMap", "flush"), only = Regex("/MixpanelAPI;")),
        tracker("Amplitude", "com/amplitude", entrances = setOf("logEvent", "logEventAsync", "uploadEvents"), only = Regex("/AmplitudeClient;")),
        tracker("Segment", "com/segment/analytics", entrances = setOf("track", "identify", "screen"), only = Regex("/Analytics;")),
        tracker("App Center", "com/microsoft/appcenter/analytics", entrances = setOf("trackEvent"), only = Regex("/Analytics;")),
        tracker("Bugsnag", "com/bugsnag/android", entrances = setOf("notify"), only = Regex("/Bugsnag;")),
        tracker("Sentry", "io/sentry", entrances = emptySet(), flags = mapOf("io.sentry.auto-init" to "false")),
        tracker("AppMetrica", "com/yandex/metrica", "io/appmetrica/analytics", entrances = setOf("reportEvent"), only = Regex("/(YandexMetrica|AppMetrica);")),
        tracker("Comscore", "com/comscore", entrances = setOf("start"), only = Regex("/Analytics;")),
        tracker("Flurry", "com/flurry", entrances = setOf("build", "onStartSession"), only = Regex("/FlurryAgent(\\\$Builder)?;")),
        tracker("UXCam", "com/uxcam", entrances = setOf("startWithKey", "startWithConfiguration"), only = Regex("/UXCam;"))
    )

    fun of(patch: MadePatch) = (if (patch.kind == MadeKind.ADS) ads else trackers).firstOrNull { it.title == patch.target }
}

/** Tells the code of the app from the libraries in it. */
internal class OwnCode(packageName: String) {
    private val own = packageName.split('.').let { parts ->
        val base = "L" + parts.take(2).joinToString("/") + "/"
        // com.google.android.youtube is no part of every library Google has
        if (LIBRARIES.any { it.startsWith(base) || base.startsWith(it) }) "L" + parts.joinToString("/") + "/" else base
    }

    operator fun contains(type: String) = type.startsWith(own) ||
        LIBRARIES.none { type.startsWith(it) } && Sdks.ads.none { it.owns(type) } && Sdks.trackers.none { it.owns(type) }

    private companion object {
        val LIBRARIES = listOf(
            "android", "androidx", "com/google", "com/android", "kotlin", "kotlinx", "java", "javax", "j$", "dalvik", "okhttp3", "okio", "retrofit2",
            "com/facebook", "com/squareup", "com/bumptech", "com/airbnb", "com/amazonaws", "com/amazon", "com/microsoft", "com/huawei", "com/samsung",
            "com/unity3d", "com/onesignal", "com/braze", "com/appboy", "com/stripe", "com/paypal", "com/revenuecat", "com/adapty", "com/applovin",
            "com/ironsource", "com/bytedance", "com/mbridge", "com/chartboost", "com/inmobi", "com/fyber", "com/tapjoy", "com/yandex", "com/zendesk",
            "com/intercom", "com/sun", "com/fasterxml", "com/github", "com/jakewharton", "com/tencent", "com/alibaba", "com/hbb20", "com/caverock",
            "io/reactivex", "io/realm", "io/ktor", "io/grpc", "io/netty", "io/branch", "io/flutter", "io/sentry", "io/intercom", "io/github/davidggjg/patchwork/hook",
            "org/apache", "org/json", "org/jetbrains", "org/intellij", "org/joda", "org/bouncycastle", "org/conscrypt", "org/chromium", "org/webrtc",
            "org/koin", "org/slf4j", "org/greenrobot", "org/jsoup", "org/w3c", "org/xml", "org/threeten", "dagger", "coil", "coil3", "timber", "rx",
            "bolts", "butterknife", "leakcanary", "net/openid", "net/sqlcipher", "zendesk", "expo", "cn/jpush", "javassist", "junit"
        ).map { "L$it/" }
    }
}
