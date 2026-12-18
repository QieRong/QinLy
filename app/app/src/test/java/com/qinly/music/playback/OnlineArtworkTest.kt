package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineArtworkTest {

    @Test
    fun upgradeImageUrl_upgradesAllThreeProvidersToHttpsHd() {
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/20200620/abc.jpg",
            OnlineArtwork.upgradeImageUrl("http://imge.kugou.com/stdmusic/{size}/20200620/abc.jpg"),
        )
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/xx/600x600bb.jpg",
            OnlineArtwork.upgradeImageUrl("https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/xx/100x100bb.jpg"),
        )
        assertEquals(
            "https://p1.music.126.net/abc/123.jpg?param=640y640",
            OnlineArtwork.upgradeImageUrl("http://p1.music.126.net/abc/123.jpg"),
        )
    }

    @Test
    fun detectScriptAndStore_handlesGlobalLanguagesAccurately() {
        // 华语（含简繁/粤语）
        assertEquals(OnlineArtwork.TrackScript.Chinese, OnlineArtwork.detectScript("爱人错过", "告五人"))
        assertEquals(OnlineArtwork.TrackScript.Chinese, OnlineArtwork.detectScript("海闊天空", "Beyond"))
        // 日语（含汉字+假名、英文歌名+日文专辑）
        assertEquals(OnlineArtwork.TrackScript.Japanese, OnlineArtwork.detectScript("彼女は旅に出る", "鎖那"))
        assertEquals(OnlineArtwork.TrackScript.Japanese, OnlineArtwork.detectScript("YELLOW", "神山羊", "しあわせなおとな"))
        assertEquals("jp", OnlineArtwork.preferredItunesCountry("カタオモイ (单相思)", "Aimer"))
        // 韩语
        assertEquals(OnlineArtwork.TrackScript.Korean, OnlineArtwork.detectScript("봄날", "BTS"))
        assertEquals("kr", OnlineArtwork.preferredItunesCountry("봄날", "BTS"))
        // 英语 / 欧语 / 俄 / 泰 / 越 / 阿 / 印地语
        assertEquals("us", OnlineArtwork.preferredItunesCountry("Galway Girl", "Ed Sheeran"))
        assertEquals("us", OnlineArtwork.preferredItunesCountry("Dernière Danse", "Indila"))
        assertEquals("us", OnlineArtwork.preferredItunesCountry("Voilà", "Barbara Pravi"))
        assertEquals("us", OnlineArtwork.preferredItunesCountry("Señorita", "Shawn Mendes"))
        assertEquals("ru", OnlineArtwork.preferredItunesCountry("Группа крови", "Кино"))
        assertEquals("th", OnlineArtwork.preferredItunesCountry("โต๊ะริม", "NONT TANONT"))
        assertEquals("vn", OnlineArtwork.preferredItunesCountry("Lạc Trôi", "Sơn Tùng M-TP"))
        assertEquals("ae", OnlineArtwork.preferredItunesCountry("تملي معاك", "عمرو دياب"))
        assertEquals("in", OnlineArtwork.preferredItunesCountry("तुम ही हो", "अरिजीत सिंह"))
    }

    @Test
    fun foldAndParseQuery_handlesDiacriticsBracketsAndUnlabeledFilenames() {
        // 法语 / 西语 / 德语 / 越语 / 俄语变音符折叠
        assertTrue(OnlineArtwork.titlesMatch("Dernière Danse", "Derniere Danse"))
        assertTrue(OnlineArtwork.titlesMatch("Señorita", "Senorita"))
        assertTrue(OnlineArtwork.titlesMatch("Straße", "Strasse"))
        assertTrue(OnlineArtwork.titlesMatch("See Tình", "See Tinh"))
        assertTrue(OnlineArtwork.titlesMatch("Ёлка", "Елка"))
        // 日文假名浊音绝不与清音误合并
        assertFalse(OnlineArtwork.titlesMatch("が", "か"))
        // 剥离中文译名括号，保留版本标记
        assertEquals("カタオモイ", OnlineArtwork.stripNonVariantBrackets("カタオモイ (单相思)"))
        assertEquals("ハレハレヤ", OnlineArtwork.stripNonVariantBrackets("ハレハレヤ（朗朗晴天）"))
        assertEquals("スパークル (movie ver.)", OnlineArtwork.stripNonVariantBrackets("スパークル (movie ver.)"))
        // 无标签音频「歌手-歌名」自动解析
        val q = OnlineArtwork.parseQuery("Zedd,Selena Gomez-I Want You to Know", "未知艺人", "MiShare")
        assertNotNull(q)
        assertEquals("I Want You to Know", q!!.title)
        assertEquals("Zedd,Selena Gomez", q.artist)
    }

    @Test
    fun scoreCandidate_prefersSameAlbumAndRejectsWrongArtist() {
        val exact = OnlineArtwork.ArtworkCandidate("爱人错过", "告五人", "我肯定在几百年前就说过爱你", "https://a.jpg")
        val live = OnlineArtwork.ArtworkCandidate("爱人错过 (Live)", "告五人", "演唱会现场", "https://b.jpg")
        val wrongArtist = OnlineArtwork.ArtworkCandidate("爱人错过", "某翻唱歌手", "翻唱集", "https://c.jpg")

        val exactScore = OnlineArtwork.scoreCandidate("爱人错过", "告五人", "我肯定在几百年前就说过爱你", exact)
        val liveScore = OnlineArtwork.scoreCandidate("爱人错过", "告五人", "我肯定在几百年前就说过爱你", live)
        val wrongScore = OnlineArtwork.scoreCandidate("爱人错过", "告五人", "我肯定在几百年前就说过爱你", wrongArtist)

        assertTrue("同专辑原版应高分", exactScore > liveScore)
        assertTrue("无关歌手应被拦截", wrongScore < 0)

        // 外语带括号译名也能正常得分匹配
        val aimer = OnlineArtwork.ArtworkCandidate("カタオモイ", "Aimer", "daydream", "https://d.jpg")
        assertTrue(OnlineArtwork.scoreCandidate("カタオモイ (单相思)", "Aimer", "デイドリーム", aimer) > 0)
    }
}
