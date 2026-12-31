package guru.junaid.directory.web;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.resource.ResourceUrlProvider;

@Component
class Scripts {

    private final Resource[] files;
    private final ResourceUrlProvider addresses;

    Scripts(@Value("classpath:/static/js/*.js") Resource[] files, ResourceUrlProvider addresses) {
        this.files = files.clone();
        this.addresses = addresses;
    }

    public Map<String, String> imports() {
        return Arrays.stream(files)
                .map(file -> "/js/" + file.getFilename())
                .collect(Collectors.toMap(Function.identity(), addresses::getForLookupPath));
    }
}
