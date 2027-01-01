package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.mysql.DemoReset;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Component
class DemoResetOnRequest implements HandlerInterceptor, WebMvcConfigurer {

    private static final String CHANGING = DemoResetOnRequest.class.getName();

    private final DemoReset demo;
    private final Proof proof;

    DemoResetOnRequest(DemoReset demo, Proof proof) {
        this.demo = demo;
        this.proof = proof;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        demo.restoreIfDue(this::isRebuilding, proof::discardMeasurements);

        if (isChange(request)) {
            demo.beginChange();
            request.setAttribute(CHANGING, true);
        }

        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception exception) {
        if (request.getAttribute(CHANGING) == null) {
            return;
        }

        var isSuccess = exception == null && response.getStatus() / 100 == 2;

        demo.endChange(isSuccess && !isRebuild(request));
    }

    private boolean isRebuilding() {
        return proof.rebuild().state() == RebuildState.RUNNING;
    }

    private static boolean isChange(HttpServletRequest request) {
        var admin = request.getContextPath() + "/admin/";

        return "POST".equals(request.getMethod()) && request.getRequestURI().startsWith(admin);
    }

    private static boolean isRebuild(HttpServletRequest request) {
        return request.getRequestURI().endsWith("/admin/rebuild");
    }
}
