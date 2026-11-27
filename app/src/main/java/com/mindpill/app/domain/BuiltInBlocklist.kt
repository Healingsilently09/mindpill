package com.mindpill.app.domain

/** Built-in, fully offline 18+ blocklist. Sub-domains of every listed domain are covered too. */
object BuiltInBlocklist {

    val tlds: List<String> = listOf("xxx", "porn", "sex", "adult", "sexy")

    /** Distinctive fragments that almost never appear in safe text, matched anywhere. */
    val substrings: List<String> = listOf(
        "porn", "hentai", "xvideo", "xnxx", "xhamster", "onlyfans", "chaturbate", "brazzers",
        "spankbang", "redtube", "youjizz", "livejasmin", "stripchat", "bongacams", "camsoda",
        "myfreecams", "nsfw", "rule34", "fapello", "fapster", "cumshot", "blowjob", "gangbang",
        "bukkake", "creampie", "deepthroat", "camgirl", "camwhore", "sexcam", "sexchat",
    )

    /** Whole-word keywords and phrases (token boundaries required). */
    val keywords: List<String> = listOf(
        "xxx", "milf", "nude", "nudes", "nudity", "naked girls", "naked women", "naked men",
        "boobs", "tits", "titties", "pussy", "dildo", "fetish", "bdsm", "erotic video", "erotic videos",
        "sex video", "sex videos", "sex tape", "sex movie", "sex movies", "free sex", "live sex",
        "sex cam", "sex cams", "sex chat", "adult video", "adult videos", "adult content", "adult movies",
        "escort service", "escort services", "call girls", "only fans", "leaked nudes", "hot girls naked",
        "strip club live", "lesbian sex", "anal sex", "oral sex", "handjob", "threesome sex",
        "fansly", "erome", "beeg", "tnaflix", "eporner", "hqporner", "nhentai", "camsex",
        "18 only", "nsfw content", "playboy tv", "hustler tv", "jav uncensored",
    )

    val domains: List<String> = listOf(
        // Tube sites
        "pornhub.com", "pornhub.org", "pornhubpremium.com", "xvideos.com", "xvideos2.com", "xvideos.es",
        "xnxx.com", "xnxx.tv", "xhamster.com", "xhamster.desi", "xhamster2.com", "xhamsterlive.com",
        "redtube.com", "youporn.com", "tube8.com", "spankbang.com", "eporner.com", "tnaflix.com",
        "empflix.com", "drtuber.com", "txxx.com", "hclips.com", "hdzog.com", "upornia.com",
        "porntrex.com", "hqporner.com", "porn.com", "pornone.com", "porndig.com", "pornoxo.com",
        "4tube.com", "fux.com", "porntube.com", "sunporno.com", "beeg.com", "motherless.com",
        "youjizz.com", "keezmovies.com", "extremetube.com", "spankwire.com", "thumbzilla.com",
        "porn300.com", "pornktube.com", "xozilla.com", "anysex.com", "vjav.com", "javhd.com",
        "javlibrary.com", "missav.com", "jable.tv", "rule34.xxx", "rule34.paheal.net", "rule34video.com",
        "nhentai.net", "hentaihaven.xxx", "hanime.tv", "e-hentai.org", "exhentai.org", "gelbooru.com",
        "danbooru.donmai.us", "fapello.com", "erome.com", "thothub.to", "sxyprn.com", "pornpics.com",
        "imagefap.com", "literotica.com", "sex.com", "heavy-r.com", "efukt.com", "ixxx.com",
        "tubegalore.com", "porzo.com", "porngo.com", "noodlemagazine.com", "pornmd.com", "fuq.com",
        "nuvid.com", "lobstertube.com", "alohatube.com", "porn7.xxx", "xcafe.com", "yourporn.sexy",
        "daftsex.com", "perfectgirls.net", "pornhat.com", "goodporn.to", "whoreshub.com", "shooshtime.com",
        "pornerbros.com", "porndoe.com", "xbabe.com", "vporn.com", "slutload.com", "nudevista.com",
        "pornrox.com", "pornburst.xxx", "xtube.com", "zbporn.com", "camwhores.tv", "bellesa.co",
        "xxxbunker.com", "jizzbunker.com", "freeones.com", "babepedia.com", "boobpedia.com", "iafd.com",
        // Studios & premium
        "brazzers.com", "realitykings.com", "bangbros.com", "naughtyamerica.com", "mofos.com",
        "digitalplayground.com", "teamskeet.com", "vixen.com", "blacked.com", "tushy.com",
        "evilangel.com", "kink.com", "private.com", "playboy.com", "hustler.com", "penthouse.com",
        "metart.com", "twistys.com", "nubiles.net", "fakehub.com", "babes.com", "letsdoeit.com",
        // Cams & creator platforms
        "chaturbate.com", "stripchat.com", "livejasmin.com", "bongacams.com", "myfreecams.com",
        "camsoda.com", "cam4.com", "flirt4free.com", "imlive.com", "streamate.com", "cams.com",
        "camster.com", "jerkmate.com", "onlyfans.com", "fansly.com", "manyvids.com", "clips4sale.com",
        "iwantclips.com", "loyalfans.com", "fancentro.com", "justfor.fans",
        // Hookup / escort
        "adultfriendfinder.com", "ashleymadison.com", "fling.com", "benaughty.com", "eros.com",
        "slixa.com", "tryst.link", "skipthegames.com", "listcrawler.com", "megapersonals.eu",
    )
}
