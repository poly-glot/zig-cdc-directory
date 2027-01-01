package guru.junaid.directory.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorViewResolver;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.WebUtils;

@Component
class ErrorPages implements ErrorViewResolver {

    private final Answering answering;
    private final ErrorAttributes errors;

    ErrorPages(Answering answering, ErrorAttributes errors) {
        this.answering = answering;
        this.errors = errors;
    }

    @Override
    public ModelAndView resolveErrorView(HttpServletRequest request, HttpStatus status, Map<String, Object> model) {
        var failure = errors.getError(new ServletWebRequest(request)) instanceof StoreFailure found ? found : null;
        var store = failure == null ? answering.choose(storeCookie(request)).directory().store() : failure.store();

        return new ModelAndView("error", Answering.shell(store, 0), status)
                .addObject("hasStoreFailed", failure != null)
                .addObject("isMissing", status == HttpStatus.NOT_FOUND);
    }

    private static String storeCookie(HttpServletRequest request) {
        var cookie = WebUtils.getCookie(request, "__session");

        return cookie == null ? null : cookie.getValue();
    }
}
