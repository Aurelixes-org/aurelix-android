package link.aurelixes.android.core.shared

/**
 * Resolves a country/region ISO-3166 alpha-2 code and flag emoji from a proxy node's display name.
 * Aligned with `aurelix-apple/Packages/AurelixCore/Sources/AurelixShared/ProxyRegionFlag.swift`.
 */
object ProxyRegionFlag {
    private val exactIgnoredNames = setOf(
        "auto", "direct", "reject", "block", "proxy", "global", "fallback", "select",
        "urltest", "loadbalance", "relay",
        "自动选择", "自动", "直连", "拒绝", "故障转移", "负载均衡", "节点选择",
    )

    private val keywordRules: List<Pair<List<String>, String>> = listOf(
        listOf("香港", "hong kong", "hongkong") to "HK",
        listOf("台湾", "台灣", "台北", "高雄", "新北", "桃園", "台中", "taiwan", "taipei") to "TW",
        listOf("澳门", "澳門", "macau", "macao") to "MO",
        listOf("日本", "东京", "東京", "大阪", "名古屋", "福冈", "福岡", "札幌", "京都", "冲绳", "japan", "tokyo", "osaka") to "JP",
        listOf("新加坡", "狮城", "獅城", "星洲", "singapore") to "SG",
        listOf("韩国", "韓國", "首尔", "首爾", "釜山", "春川", "korea", "seoul") to "KR",
        listOf("澳大利亚", "澳大利亞", "澳洲", "悉尼", "墨尔本", "布里斯班", "珀斯", "australia", "sydney", "melbourne") to "AU",
        listOf("新西兰", "新西蘭", "奥克兰", "new zealand", "auckland") to "NZ",
        listOf(
            "美国", "美國", "洛杉矶", "洛杉磯", "圣何塞", "聖何塞", "西雅图", "西雅圖",
            "纽约", "紐約", "硅谷", "达拉斯", "達拉斯", "凤凰城", "芝加哥", "迈阿密",
            "亚特兰大", "阿什本", "俄勒冈", "华盛顿", "united states", "america",
            "los angeles", "san jose", "seattle", "new york", "dallas", "chicago",
            "miami", "silicon valley", "ashburn", "phoenix", "oregon", "usa",
        ) to "US",
        listOf("英国", "英國", "伦敦", "倫敦", "曼彻斯特", "united kingdom", "britain", "england", "london") to "GB",
        listOf("德国", "德國", "法兰克福", "法蘭克福", "柏林", "慕尼黑", "germany", "frankfurt", "berlin") to "DE",
        listOf("法国", "法國", "巴黎", "马赛", "france", "paris") to "FR",
        listOf("荷兰", "荷蘭", "阿姆斯特丹", "netherlands", "holland", "amsterdam") to "NL",
        listOf("加拿大", "多伦多", "多倫多", "温哥华", "溫哥華", "蒙特利尔", "canada", "toronto", "vancouver", "montreal") to "CA",
        listOf("印度", "孟买", "孟買", "新德里", "班加罗尔", "海得拉巴", "india", "mumbai", "delhi", "bangalore") to "IN",
        listOf("俄罗斯", "俄羅斯", "莫斯科", "圣彼得堡", "伯力", "新西伯利亚", "russia", "moscow") to "RU",
        listOf("土耳其", "伊斯坦布尔", "伊斯坦布爾", "安卡拉", "turkey", "turkiye", "istanbul") to "TR",
        listOf("马来西亚", "馬來西亞", "吉隆坡", "新山", "malaysia", "kuala lumpur") to "MY",
        listOf("泰国", "泰國", "曼谷", "thailand", "bangkok") to "TH",
        listOf("越南", "河内", "胡志明", "vietnam", "hanoi", "ho chi minh") to "VN",
        listOf("菲律宾", "菲律賓", "马尼拉", "philippines", "manila") to "PH",
        listOf("印度尼西亚", "印度尼西亞", "印尼", "雅加达", "indonesia", "jakarta") to "ID",
        listOf("阿联酋", "阿聯酋", "迪拜", "阿布扎比", "united arab emirates", "dubai") to "AE",
        listOf("瑞士", "苏黎世", "日内瓦", "switzerland", "zurich") to "CH",
        listOf("瑞典", "斯德哥尔摩", "sweden", "stockholm") to "SE",
        listOf("意大利", "義大利", "米兰", "罗马", "italy", "milan", "rome") to "IT",
        listOf("西班牙", "马德里", "巴塞罗那", "spain", "madrid", "barcelona") to "ES",
        listOf("波兰", "波蘭", "华沙", "poland", "warsaw") to "PL",
        listOf("爱尔兰", "愛爾蘭", "都柏林", "ireland", "dublin") to "IE",
        listOf("芬兰", "芬蘭", "赫尔辛基", "finland", "helsinki") to "FI",
        listOf("挪威", "奥斯陆", "norway", "oslo") to "NO",
        listOf("丹麦", "丹麥", "哥本哈根", "denmark", "copenhagen") to "DK",
        listOf("奥地利", "奧地利", "维也纳", "austria", "vienna") to "AT",
        listOf("比利时", "比利時", "布鲁塞尔", "belgium", "brussels") to "BE",
        listOf("葡萄牙", "里斯本", "portugal", "lisbon") to "PT",
        listOf("捷克", "布拉格", "czech", "prague") to "CZ",
        listOf("匈牙利", "布达佩斯", "hungary", "budapest") to "HU",
        listOf("希腊", "希臘", "雅典", "greece", "athens") to "GR",
        listOf("罗马尼亚", "羅馬尼亞", "romania", "bucharest") to "RO",
        listOf("乌克兰", "烏克蘭", "基辅", "ukraine", "kyiv") to "UA",
        listOf("以色列", "特拉维夫", "israel", "tel aviv") to "IL",
        listOf("沙特", "利雅得", "saudi") to "SA",
        listOf("巴西", "圣保罗", "聖保羅", "brazil", "sao paulo") to "BR",
        listOf("阿根廷", "布宜诺斯艾利斯", "argentina", "buenos aires") to "AR",
        listOf("墨西哥", "mexico") to "MX",
        listOf("智利", "圣地亚哥", "chile", "santiago") to "CL",
        listOf("哥伦比亚", "colombia") to "CO",
        listOf("南非", "约翰内斯堡", "south africa", "johannesburg") to "ZA",
        listOf("埃及", "开罗", "egypt", "cairo") to "EG",
        listOf("尼日利亚", "nigeria") to "NG",
        listOf("巴基斯坦", "pakistan") to "PK",
        listOf("哈萨克斯坦", "kazakhstan") to "KZ",
        listOf("中国", "中國", "回国", "回國", "上海", "北京", "广州", "深圳", "杭州", "china") to "CN",
    )

    private val isoTokenMap: Map<String, String> = mapOf(
        "HK" to "HK", "TW" to "TW", "MO" to "MO", "JP" to "JP", "SG" to "SG",
        "KR" to "KR", "AU" to "AU", "NZ" to "NZ", "US" to "US", "GB" to "GB",
        "UK" to "GB", "DE" to "DE", "FR" to "FR", "NL" to "NL", "CA" to "CA",
        "IN" to "IN", "RU" to "RU", "TR" to "TR", "MY" to "MY", "TH" to "TH",
        "VN" to "VN", "PH" to "PH", "ID" to "ID", "AE" to "AE", "CH" to "CH",
        "SE" to "SE", "IT" to "IT", "ES" to "ES", "PL" to "PL", "IE" to "IE",
        "FI" to "FI", "NO" to "NO", "DK" to "DK", "AT" to "AT", "BE" to "BE",
        "PT" to "PT", "CZ" to "CZ", "HU" to "HU", "GR" to "GR", "RO" to "RO",
        "UA" to "UA", "IL" to "IL", "SA" to "SA", "BR" to "BR", "AR" to "AR",
        "MX" to "MX", "CL" to "CL", "CO" to "CO", "ZA" to "ZA", "EG" to "EG",
        "NG" to "NG", "PK" to "PK", "KZ" to "KZ", "CN" to "CN",
    )

    fun containsFlagEmoji(text: String): Boolean {
        var previousWasIndicator = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isIndicator = cp in 0x1F1E6..0x1F1FF
            if (isIndicator && previousWasIndicator) return true
            previousWasIndicator = isIndicator
            i += Character.charCount(cp)
        }
        return false
    }

    fun isoCode(forNodeName: String): String? {
        val trimmed = forNodeName.trim()
        if (trimmed.isEmpty()) return null
        val lowered = trimmed.lowercase()
        if (lowered in exactIgnoredNames) return null

        for ((keywords, iso) in keywordRules) {
            if (keywords.any { lowered.contains(it) }) {
                return iso
            }
        }

        val tokens = trimmed.uppercase().split(Regex("[^A-Z0-9]+"))
        for (token in tokens) {
            val mapped = isoTokenMap[token]
            if (mapped != null) return mapped
        }
        return null
    }

    fun flag(forNodeName: String): String? = isoCode(forNodeName)?.let(::emojiForIsoCode)

    fun displayName(nodeName: String): String {
        if (containsFlagEmoji(nodeName)) return nodeName
        val detected = flag(nodeName) ?: return nodeName
        return "$detected $nodeName"
    }

    fun emojiForIsoCode(code: String): String? {
        val upper = code.uppercase()
        if (upper.length != 2) return null
        val sb = StringBuilder()
        for (ch in upper) {
            if (ch !in 'A'..'Z') return null
            val cp = 0x1F1E6 + (ch - 'A')
            sb.appendCodePoint(cp)
        }
        return sb.toString()
    }
}
