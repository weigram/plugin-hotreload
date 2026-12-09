package demo.springboot;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
public class App {

    @Autowired
    private ApplicationContext context;

    public static void main(String[] args) {
        SpringApplication.run(App.class, args);
        System.out.println("### STARTED pid="
                + java.lang.management.ManagementFactory.getRuntimeMXBean().getName());
    }

    @GetMapping("/state")
    public String state() {
        return new Greeter().text();
    }

    @GetMapping("/beans")
    public String beans() {
        return String.join(",", context.getBeanDefinitionNames());
    }
}
