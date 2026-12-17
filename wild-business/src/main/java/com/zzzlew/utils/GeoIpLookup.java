package com.zzzlew.utils;

import com.maxmind.geoip2.DatabaseReader;
import com.maxmind.geoip2.exception.GeoIp2Exception;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;

@Slf4j
@Component
public class GeoIpLookup {
    private final DatabaseReader reader;

    public GeoIpLookup(@Value("${wild.websocket.geoip:classpath:geoip/GeoLite2-City.mmdb}") Resource resource) {
        DatabaseReader loaded = null;
        if (resource.exists()) {
            try (var stream = resource.getInputStream()) {
                loaded = new DatabaseReader.Builder(stream).locales(List.of("zh-CN", "en")).build();
            } catch (IOException error) {
                log.warn("GeoIP 地区库加载失败");
            }
        }
        reader = loaded;
    }

    public String region(InetAddress address) {
        if (address == null) {
            return "未知地区";
        }
        if (address.isLoopbackAddress()) {
            return "本机";
        }
        if (address.isSiteLocalAddress() || address.isLinkLocalAddress()
                || (address.getAddress().length == 16 && (address.getAddress()[0] & 0xfe) == 0xfc)) {
            return "内网";
        }
        if (reader == null) {
            return "地区库未配置";
        }
        try {
            var city = reader.tryCity(address);
            if (city.isPresent()) {
                String region = city.get().getMostSpecificSubdivision().getName();
                String country = city.get().getCountry().getName();
                return region != null ? region : country != null ? country : "未知地区";
            }
        } catch (GeoIp2Exception | IOException error) {
            log.debug("在线用户地区查询失败");
        }
        return "未知地区";
    }

    public String mask(InetAddress address) {
        if (address == null) {
            return "未知IP";
        }
        byte[] ip = address.getAddress();
        if (ip.length == 4) {
            return (ip[0] & 255) + "." + (ip[1] & 255) + ".*.*";
        }
        return String.format("%02x%02x:%02x%02x:%02x%02x:%02x%02x::*",
                ip[0], ip[1], ip[2], ip[3], ip[4], ip[5], ip[6], ip[7]);
    }

    @PreDestroy
    public void close() throws IOException {
        if (reader != null) {
            reader.close();
        }
    }
}
