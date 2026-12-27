package link.aurelixes.android.core.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomRuleInputParserTest {

    @Test
    fun parsesDomainsUrlsAndWildcardsInAutoMode() {
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_SUFFIX, "example.com"),
            CustomRuleInputParser.parse("Example.COM"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_SUFFIX, "example.com"),
            CustomRuleInputParser.parse("*.example.com"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_SUFFIX, "api.example.com"),
            CustomRuleInputParser.parse("https://api.example.com:8443/v1/users?foo=bar#top"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_SUFFIX, "sub.example.org"),
            CustomRuleInputParser.parse("http://user:pass@sub.example.org:8080/path"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_SUFFIX, "example.com"),
            CustomRuleInputParser.parse(".example.com."),
        )
    }

    @Test
    fun parsesIpv4Ipv6AndCidrInAutoMode() {
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "1.1.1.1/32"),
            CustomRuleInputParser.parse("1.1.1.1"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "10.0.0.0/8"),
            CustomRuleInputParser.parse("10.0.0.0/8"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "192.168.1.10/32"),
            CustomRuleInputParser.parse("http://192.168.1.10:8080/admin"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR6, "2001:db8::1/128"),
            CustomRuleInputParser.parse("2001:DB8::1"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR6, "2001:db8::1/128"),
            CustomRuleInputParser.parse("https://[2001:db8::1]:443/test"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR6, "2001:db8::/32"),
            CustomRuleInputParser.parse("2001:db8::/32"),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR6, "::ffff:192.0.2.1/128"),
            CustomRuleInputParser.parse("::ffff:192.0.2.1"),
        )
    }

    @Test
    fun supportsManualMatchModes() {
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN, "www.github.com"),
            CustomRuleInputParser.parse("https://www.github.com/org/repo", CustomRuleMatchMode.DOMAIN),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.DOMAIN_KEYWORD, "google"),
            CustomRuleInputParser.parse("Google", CustomRuleMatchMode.DOMAIN_KEYWORD),
        )
        assertEquals(
            CustomRuleParseResult.Success(CustomRuleMatchType.IP_CIDR, "8.8.8.0/24"),
            CustomRuleInputParser.parse("8.8.8.0/24", CustomRuleMatchMode.IP_CIDR),
        )
        val nonIpInIpMode = CustomRuleInputParser.parse("example.com", CustomRuleMatchMode.IP_CIDR)
        assertEquals(CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_IP_OR_CIDR), nonIpInIpMode)
    }

    @Test
    fun rejectsNumericTldsInvalidCidrsAndForbiddenCharacters() {
        // Must NOT misclassify invalid IPv4 like 999.1.1.1 as a domain
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_DOMAIN),
            CustomRuleInputParser.parse("999.1.1.1"),
        )
        // Prefix out of range
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_IP_OR_CIDR),
            CustomRuleInputParser.parse("10.0.0.1/33"),
        )
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.INVALID_IP_OR_CIDR),
            CustomRuleInputParser.parse("2001:db8::1/129"),
        )
        // Empty & forbidden characters
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.EMPTY),
            CustomRuleInputParser.parse("   "),
        )
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.FORBIDDEN_CHARACTERS),
            CustomRuleInputParser.parse("example.com,google.com"),
        )
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.FORBIDDEN_CHARACTERS),
            CustomRuleInputParser.parse("example.com\nfoo.com"),
        )
        assertEquals(
            CustomRuleParseResult.Failure(CustomRuleParseError.FORBIDDEN_CHARACTERS),
            CustomRuleInputParser.parse("\"example.com\""),
        )
        assertTrue(CustomRuleInputParser.parse("localhost") is CustomRuleParseResult.Failure)
    }
}
