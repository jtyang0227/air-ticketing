package study.air;

import java.time.Clock;
import java.time.ZoneId;

import org.apache.coyote.ProtocolHandler;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.tomcat.TomcatProtocolHandlerCustomizer;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AirApplication {
    public static void main(String[] args) {
        SpringApplication.run(AirApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }

    /**
     * 손님마다 가상 스레드를 하나씩 준다. 보통 스레드는 200개뿐이라, 결제 회사가 느린 날 답을 기다리는 손님이 다 차지하면 찾기만 하는 손님까지 멈춘다.
     * spring.threads.virtual.enabled로 한꺼번에 켜지 않는다. 그러면 @Scheduled로 도는 일들이 한 스레드에서 차례로 돌아, 하나가 길어지면 나머지가 멈춘다.
     */
    @Bean
    TomcatProtocolHandlerCustomizer<ProtocolHandler> threadPerGuest() {
        return handler -> handler.setExecutor(new VirtualThreadExecutor("guest-"));
    }
}
