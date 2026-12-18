package demo.springboot;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ValueHolder {
    @Value("${demo.upload-url:default-url}")
    private String filepath;

    public String getFilepath() { return filepath; }
}
