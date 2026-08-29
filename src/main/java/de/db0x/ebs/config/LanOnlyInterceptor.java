package de.db0x.ebs.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Wallbox actions (start/stop charging) can physically change what the car
 * does, so POST requests are restricted to private-network callers - GET
 * endpoints (status/image) stay open regardless of origin.
 *
 * Uses InetAddress.isSiteLocalAddress() (RFC1918: 10/8, 172.16/12,
 * 192.168/16) instead of a hardcoded 192.168.0.0/24 check: Docker's hairpin
 * NAT rewrites the source address to the docker0 bridge gateway (e.g.
 * 172.17.0.1) when a caller on the same host as the container hits the
 * container's own published port, so a legitimate same-host/LAN client can
 * show up as a 172.16-172.31 address too.
 */
@Component
@Slf4j
public class LanOnlyInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String remoteAddr = request.getRemoteAddr();
        if (!isPrivateNetworkAddress(remoteAddr)) {
            log.warn("🚫 rejected {} {} from {} (not a private-network address)", request.getMethod(), request.getRequestURI(), remoteAddr);
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "only allowed from the local network");
            return false;
        }
        return true;
    }

    private boolean isPrivateNetworkAddress(String remoteAddr) {
        if (remoteAddr == null) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(remoteAddr);
            return address.isSiteLocalAddress() || address.isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
