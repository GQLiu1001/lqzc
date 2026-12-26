package com.lqzc.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@RequiredArgsConstructor
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final MallInterceptor mallInterceptor;
    private final ConsulInterceptor consulInterceptor;
    private final DriverInterceptor driverInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 注册拦截器并指定拦截路径
        registry.addInterceptor(consulInterceptor)
                .addPathPatterns(
                        "/agent/**",
                        "/upload/**",
                        "/admin/share/**",
                        "/inventory/**",
                        "/logs/**",
                        "/manager/**",
                        "/orders/**",
                        "/sales/**",
                        "/selection/**",
                        "/user/**"
                )
                .excludePathPatterns(
                        "/agent/status",
                        "/user/login",
                        "/user/register",
                        "/user/reset",
                        "/swagger-ui/**");  // 拦截所有请求

        registry.addInterceptor(mallInterceptor)
                .addPathPatterns(
                        "/mall/**"
                )
                .excludePathPatterns(
                        "/mall/agent/status",
                        "/mall/customer/register",
                        "/mall/customer/login",
                        "/mall/customer/forgot-password",
                        "/mall/customer/reset-password",
                        "/mall/items/**",        // 商品列表不需要登录
                        "/mall/selection/**",    // 选品单不需要登录
                        "/mall/coupon/market",   // 领券中心可公开浏览
                        "/mall/share/resolve/**", // 分享短链公开解析落地页
                        "/mall/pay/notify/**"    // 支付网关异步回调由 RSA2 验签保护，不走用户 JWT
                );

        registry.addInterceptor(driverInterceptor)
                .addPathPatterns(
                        "/delivery/**",
                        "/driver/**",
                        "/route"
                )
                .excludePathPatterns("/driver/login");  // 拦截所有请求

    }


}
