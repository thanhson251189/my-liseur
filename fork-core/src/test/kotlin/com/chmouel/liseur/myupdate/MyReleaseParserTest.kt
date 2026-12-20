package com.chmouel.liseur.myupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MyReleaseParserTest {

    private val payload = """
        {
          "tag_name": "v0.37.0-fork.2",
          "draft": false,
          "prerelease": false,
          "html_url": "https://github.com/thanhson251189/my-liseur/releases/tag/v0.37.0-fork.2",
          "assets": [
            {
              "name": "app-foss-release.apk",
              "browser_download_url": "https://github.com/thanhson251189/my-liseur/releases/download/v0.37.0-fork.2/app-foss-release.apk",
              "size": 166938552,
              "digest": "sha256:9C4E37CC89C072340ABD3C4DFB6A821A35AF71B75135249260BA02264E1DC376"
            },
            {
              "name": "app-play-release.apk",
              "browser_download_url": "https://github.com/thanhson251189/my-liseur/releases/download/v0.37.0-fork.2/app-play-release.apk",
              "size": 230988761,
              "digest": "sha256:c1c1e302d06e4664ec8e8e305cc85fe0451c6b3a3631a399a6e9b0aba301297e"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `a release reply parses into tag version page and assets`() {
        val release = MyReleaseParser.parse(payload)!!
        assertEquals("v0.37.0-fork.2", release.tag)
        assertEquals(MyForkVersion(0, 37, 0, 2), release.version)
        assertEquals(
            "https://github.com/thanhson251189/my-liseur/releases/tag/v0.37.0-fork.2",
            release.pageUrl,
        )
        assertEquals(2, release.assets.size)
        val foss = release.assets[0]
        assertEquals(166938552L, foss.sizeBytes)
        // The digest comes back without its prefix and lowercased.
        assertEquals(
            "9c4e37cc89c072340abd3c4dfb6a821a35af71b75135249260ba02264e1dc376",
            foss.sha256,
        )
    }

    @Test
    fun `assetFor picks the APK of the running flavor and nothing else`() {
        val release = MyReleaseParser.parse(payload)!!
        assertEquals("app-foss-release.apk", release.assetFor("foss")!!.name)
        assertEquals("app-play-release.apk", release.assetFor("play")!!.name)
        assertEquals("app-foss-release.apk", release.assetFor(null)!!.name)
        assertEquals("app-foss-release.apk", release.assetFor("")!!.name)
    }

    @Test
    fun `assetFor refuses the other flavor APK`() {
        val fossOnly = """{"tag_name":"v0.37.0-fork.2","html_url":"https://example.test/r","assets":[{"name":"app-foss-release.apk","browser_download_url":"https://example.test/a.apk","size":1}]}"""
        val release = MyReleaseParser.parse(fossOnly)!!
        assertEquals("app-foss-release.apk", release.assetFor("foss")!!.name)
        assertNull(release.assetFor("play"))
    }

    @Test
    fun `drafts and prereleases never parse as updates`() {
        assertNull(MyReleaseParser.parse(payload.replace("\"draft\": false", "\"draft\": true")))
        assertNull(
            MyReleaseParser.parse(payload.replace("\"prerelease\": false", "\"prerelease\": true")),
        )
    }

    @Test
    fun `an unparsable tag or missing assets yields nothing`() {
        assertNull(MyReleaseParser.parse(payload.replace("v0.37.0-fork.2", "v0.37.0-rc.1")))
        assertNull(
            MyReleaseParser.parse("""{"tag_name":"v0.37.0-fork.2","html_url":"https://example.test/r"}"""),
        )
        assertNull(MyReleaseParser.parse("not json"))
        assertNull(MyReleaseParser.parse(""))
    }

    @Test
    fun `assets without a download address are skipped`() {
        val json = """{"tag_name":"v0.37.0-fork.2","html_url":"https://example.test/r","assets":[{"name":"app-foss-release.apk","browser_download_url":"","size":1},{"name":"checksums.txt","browser_download_url":"https://example.test/c","size":2}]}"""
        val release = MyReleaseParser.parse(json)!!
        assertEquals(1, release.assets.size)
        assertEquals("checksums.txt", release.assets[0].name)
        assertNull(release.assets[0].sha256)
    }

    @Test
    fun `null digest stays null instead of literal null string`() {
        val json = """{"tag_name":"v0.37.0-fork.2","html_url":"https://example.test/r","body":"Fixed update checks","assets":[{"name":"app-foss-release.apk","browser_download_url":"https://example.test/a.apk","size":10,"digest":null}]}"""
        val release = MyReleaseParser.parse(json)!!
        assertEquals("Fixed update checks", release.body)
        assertNull(release.assets[0].sha256)
    }

    @Test
    fun `non-sha256 or malformed digest fails verification instead of passing`() {
        val json = """{"tag_name":"v0.37.0-fork.2","html_url":"http://insecure.example/r","assets":[{"name":"app-foss-release.apk","browser_download_url":"https://example.test/a.apk","size":10,"digest":"sha512:abcd"},{"name":"bad.apk","browser_download_url":"http://example.test/b.apk","size":10}]}"""
        val release = MyReleaseParser.parse(json)!!
        assertEquals("", release.pageUrl)
        assertEquals(1, release.assets.size)
        assertEquals("invalid:sha512:abcd", release.assets[0].sha256)
    }
}
