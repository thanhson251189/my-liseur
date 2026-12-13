package com.chmouel.liseur.myupdate

import org.json.JSONObject

/**
 * This fork's release versions, as pure logic the unit tests can pin down.
 *
 * Upstream releases are `v0.37.0`; this fork tags `v0.37.0-fork.1`,
 * `v0.37.0-fork.2`, … on top of the same versionName, so ordering needs the
 * fork number next to the upstream triple. A build counts as
 * `(versionName, FORK_BUILD)`: fork.1 shipped before FORK_BUILD existed,
 * and the release rule in MY_CHANGES.md bumps it with every fork release,
 * so this build is fork.2.
 */
internal data class MyForkVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val fork: Int,
) : Comparable<MyForkVersion> {

    val label: String
        get() = if (fork > 0) "$major.$minor.$patch-fork.$fork" else "$major.$minor.$patch"

    override fun compareTo(other: MyForkVersion): Int =
        compareValuesBy(
            this, other,
            { it.major }, { it.minor }, { it.patch }, { it.fork },
        )

    companion object {
        private val TAG = Regex("""^v(\d+)\.(\d+)\.(\d+)(?:-fork\.(\d+))?$""")
        private val NAME_PREFIX = Regex("""^(\d+)\.(\d+)\.(\d+)""")
        private val NAME_FORK = Regex("""-fork\.(\d+)""")

        /** A release tag (`v0.37.0-fork.2`, or a plain upstream-style `v0.38.0`), else null. */
        fun parseTag(tag: String): MyForkVersion? =
            TAG.matchEntire(tag.trim())?.let { match ->
                val (major, minor, patch, fork) = match.destructured
                MyForkVersion(
                    major.toInt(), minor.toInt(), patch.toInt(),
                    fork.toIntOrNull() ?: 0,
                )
            }

        /** The installed build: its versionName triple plus its embedded fork number. */
        fun installed(versionName: String, forkBuild: Int): MyForkVersion? {
            val match = NAME_PREFIX.find(versionName.trim()) ?: return null
            val (major, minor, patch) = match.destructured
            val forkInName = NAME_FORK.find(versionName)
                ?.groupValues?.get(1)?.toIntOrNull()
            return MyForkVersion(
                major.toInt(), minor.toInt(), patch.toInt(),
                forkInName ?: forkBuild,
            )
        }
    }
}

/** One downloadable file of a GitHub release, as the API reports it. */
internal data class MyReleaseAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    /** Lowercase hex SHA-256 from the API digest, when GitHub reports one. */
    val sha256: String?,
)

/** The newest release of this fork's GitHub repository, parsed. */
internal data class MyRelease(
    val tag: String,
    val version: MyForkVersion,
    val pageUrl: String,
    val assets: List<MyReleaseAsset>,
) {
    /**
     * The APK built for this flavor (`app-foss-release.apk` /
     * `app-play-release.apk`, the names a local release build produces and
     * MY_CHANGES.md pins), or null when the release carries none. Installing
     * the other flavor's APK over this build would silently drop or add its
     * flavor-only features, so there is deliberately no fallback.
     */
    fun assetFor(flavor: String?): MyReleaseAsset? {
        val wanted = "app-${flavor?.takeIf { it.isNotBlank() } ?: "foss"}-release.apk"
        return assets.firstOrNull { it.name == wanted }
    }
}

/** Reads the `/releases/latest` reply. Anything unusable is null, never a crash. */
internal object MyReleaseParser {

    fun parse(json: String): MyRelease? = runCatching {
        val root = JSONObject(json)
        // The latest endpoint already excludes drafts and prereleases; the
        // guard stays so a fork prerelease can never pose as an update.
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val tag = root.optString("tag_name")
        val version = MyForkVersion.parseTag(tag) ?: return null
        val assets = mutableListOf<MyReleaseAsset>()
        val array = root.optJSONArray("assets") ?: return null
        for (index in 0 until array.length()) {
            val asset = array.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name.isBlank() || url.isBlank()) continue
            val digest = asset.optString("digest")
                .removePrefix("sha256:")
                .trim()
                .lowercase()
                .takeIf { it.isNotBlank() }
            assets += MyReleaseAsset(
                name = name,
                url = url,
                sizeBytes = asset.optLong("size"),
                sha256 = digest,
            )
        }
        MyRelease(
            tag = tag,
            version = version,
            pageUrl = root.optString("html_url"),
            assets = assets,
        )
    }.getOrNull()
}
