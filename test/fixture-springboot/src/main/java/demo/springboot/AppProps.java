package demo.springboot;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "demo")
public class AppProps {
    private String message = "props1";

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
}
