package com.ppms.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Resolves the caller's IP. X-Forwarded-For is read right to left, skipping configured proxies,
 * because entries left of the last trusted hop are written by the client and can be forged.
 */
@Component
public class ClientIpResolver {

    private static final int MAX_IP_LENGTH = 45;
    private static final int IPV6_BYTES = 16;
    private static final int IPV6_PREFIX_BYTES = 8;
    private static final Pattern IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private final List<IpAddressMatcher> trustedProxies;

    public ClientIpResolver(@Value("${ppms.security.trusted-proxy-ips}") String trustedProxyIps) {
        this.trustedProxies = Arrays.stream(trustedProxyIps.split(","))
                .map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .map(IpAddressMatcher::new)
                .toList();
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (!isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return remoteAddr;
        }
        String[] hops = forwarded.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].trim();
            if (!isValidIp(hop)) {
                return remoteAddr;
            }
            if (!isTrustedProxy(hop)) {
                return hop;
            }
        }
        return remoteAddr;
    }

    /**
     * The key rate limits count an address under. One IPv6 subscriber usually holds a whole /64, so every address in
     * it shares one key; IPv4 addresses are their own key.
     */
    public static String rateLimitKey(String ipAddress) {
        if (ipAddress == null || !ipAddress.contains(":") || !isValidIp(ipAddress)) {
            return ipAddress;
        }
        try {
            byte[] bytes = InetAddress.getByName(ipAddress).getAddress();
            if (bytes.length != IPV6_BYTES) {
                return ipAddress;
            }
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < IPV6_PREFIX_BYTES; i += 2) {
                prefix.append(Integer.toHexString(((bytes[i] & 0xff) << 8) | (bytes[i + 1] & 0xff))).append(':');
            }
            return prefix.append(":/64").toString();
        } catch (UnknownHostException e) {
            return ipAddress;
        }
    }

    private boolean isTrustedProxy(String address) {
        return isValidIp(address) && trustedProxies.stream().anyMatch(matcher -> matcher.matches(address));
    }

    static boolean isValidIp(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_IP_LENGTH) {
            return false;
        }
        if (IPV4.matcher(value).matches()) {
            return true;
        }
        return value.contains(":") && IPV6.matcher(value).matches();
    }
}
