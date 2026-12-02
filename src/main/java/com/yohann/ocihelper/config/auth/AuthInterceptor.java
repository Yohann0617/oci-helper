package com.yohann.ocihelper.config.auth;

import com.yohann.ocihelper.exception.OciException;
import com.yohann.ocihelper.service.IpSecurityService;
import com.yohann.ocihelper.utils.CommonUtils;
import com.yohann.ocihelper.utils.JwtUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * @author: Yohann
 * @date: 2024/3/30 18:03
 */
@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {

    @Value("${web.password}")
    private String password;
    
    @Autowired
    private IpSecurityService ipSecurityService;

    List<String> noTokenList = Arrays.asList(
            "/api/sys/login",
            "/api/sys/getEnableMfa",
            "/api/sys/googleLogin",
            "/api/sys/getGoogleClientId"
    );


                        @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // Check IP security first (blacklist and defense mode)
        String clientIp = getClientIp(request);
        
        if (!ipSecurityService.isIpAllowed(clientIp)) {
            log.warn("IP blocked: {}, URI: {}", clientIp, request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":-1,\"msg\":\"账号或密码不正确\"}");
            return false;
        }
        
        // 仅放行 WebSocket 端点的握手请求（/metrics/ 和 /logs），WebSocket handler 内部自行校验 token
        if ("GET".equalsIgnoreCase(request.getMethod()) && "websocket".equalsIgnoreCase(request.getHeader("Upgrade"))) {
            String uri = request.getRequestURI();
            if (uri != null && (uri.startsWith("/metrics/") || uri.equals("/logs"))) {
                return true;
            }
        }

        // 放行预检请求（OPTIONS）
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            response.setStatus(HttpServletResponse.SC_OK); // 直接返回 200 状态码
            return true;
        }

        String authorizationHeader = request.getHeader("Authorization");
        String uri = request.getRequestURI();
        // 公开接口（登录等）直接放行
        if (noTokenList.contains(uri)) {
            return true;
        }
        // 静态前端资源直接放行（index.html、js/css/图片等，由 classpath:/dist/ 提供）；
        // /api 下的路径永远不算静态资源，必须走 token 校验
        if (isStaticResource(uri)) {
            return true;
        }
        // 其余路径一律要求有效 Bearer token。原来只校验包含 "/api" 的 URI，
        // 导致 /chat 等非 /api 路由可无鉴权访问（CWE-306，见 issue #54），
        // 今后新增的非 /api 路由默认也被保护
        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String token = authorizationHeader.substring(7); // 去掉"Bearer "前缀
            // 验证token（这里可以调用你的验证逻辑）
            if (validateToken(token)) {
                return true; // 继续处理请求
            }
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        throw new OciException(401, "无权限");
    }

    /**
     * 静态前端资源（由 classpath:/dist/ 提供）：首页、favicon、js/css/图片/字体等。
     * /api 下的路径永远不算静态资源，必须走 token 校验。
     */
    private boolean isStaticResource(String uri) {
        if (uri == null || uri.startsWith("/api/") || uri.equals("/api")) {
            return false;
        }
        if (uri.equals("/") || uri.equals("/index.html") || uri.equals("/favicon.ico")) {
            return true;
        }
        if (uri.startsWith("/js/") || uri.startsWith("/css/") || uri.startsWith("/assets/")
                || uri.startsWith("/static/") || uri.startsWith("/webjars/")
                || uri.startsWith("/img/") || uri.startsWith("/fonts/")) {
            return true;
        }
        String lower = uri.toLowerCase(Locale.ROOT);
        return lower.endsWith(".html") || lower.endsWith(".js") || lower.endsWith(".css")
                || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".svg") || lower.endsWith(".ico")
                || lower.endsWith(".woff") || lower.endsWith(".woff2") || lower.endsWith(".ttf")
                || lower.endsWith(".eot") || lower.endsWith(".map") || lower.endsWith(".txt");
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView modelAndView) throws Exception {
        HandlerInterceptor.super.postHandle(request, response, handler, modelAndView);
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) throws Exception {
        HandlerInterceptor.super.afterCompletion(request, response, handler, ex);
    }

        private boolean validateToken(String token) {
        return !CommonUtils.isTokenExpired(token) && JwtUtils.verifyToken(token, password);
    }
    
    /**
     * Get client IP address (supports proxy headers)
     * 
     * @param request HTTP request
     * @return client IP address
     */
    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            // X-Forwarded-For may contain multiple IPs, take the first one
            int index = ip.indexOf(',');
            if (index != -1) {
                ip = ip.substring(0, index);
            }
            return ip.trim();
        }
        
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.trim();
        }
        
        ip = request.getHeader("Proxy-Client-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.trim();
        }
        
        ip = request.getHeader("WL-Proxy-Client-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.trim();
        }
        
        return request.getRemoteAddr();
    }
}
