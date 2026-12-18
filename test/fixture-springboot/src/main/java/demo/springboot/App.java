package demo.springboot;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
public class App {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PointMapper pointMapper;
    @Autowired
    private AppProps props;
    @Autowired
    private ValueHolder valueHolder;

    public static void main(String[] args) {
        SpringApplication.run(App.class, args);
        System.out.println("### STARTED pid="
                + java.lang.management.ManagementFactory.getRuntimeMXBean().getName());
    }

    @Bean
    CommandLineRunner seed(JdbcTemplate jdbc) {
        return args -> {
            jdbc.execute("create table if not exists point (id bigint primary key, code varchar(32), name varchar(64))");
            jdbc.execute("merge into point (id, code, name) key (id) values (1, 'P1', 'Point One')");
            jdbc.execute("merge into point (id, code, name) key (id) values (2, 'P2', 'Point Two')");
        };
    }

    @GetMapping("/state")
    public String state() {
        return new Greeter().text();
    }

    @GetMapping("/beans")
    public String beans() {
        return String.join(",", context.getBeanDefinitionNames());
    }

    /** selectList is injected by MyBatis-Plus, with no XML statement. */
    @GetMapping("/mp")
    public String mp() {
        List<Point> points = pointMapper.selectList(null);
        return "mp=" + points.size();
    }

    /** Comes from the mapper XML, so a reload must change it. */
    @GetMapping("/xml")
    public String xml() {
        return pointMapper.xmlValue();
    }

    /** Keeps the call on the stack while the test reloads {@link Slow}. */
    @GetMapping("/hold")
    public String hold() throws InterruptedException {
        return new Slow().hold();
    }

    /** @Value field: must be re-injected when the configuration changes. */
    @GetMapping("/value")
    public String value() {
        return valueHolder.getFilepath();
    }

    /** @ConfigurationProperties value, rebound when the properties change. */
    @GetMapping("/props")
    public String props() {
        return props.getMessage();
    }
}
