package org.puregxl.ragent.bootstrap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RAgent 唯一启动入口，扫描业务模块，framework 和 infra 通过自动装配接入。
 */
@SpringBootApplication(scanBasePackages = {
        "org.puregxl.ragent.bootstrap",
        "org.puregxl.ragent.agent",
        "org.puregxl.ragent.rag",
        "org.puregxl.ragent.system"
})
public class BootstrapApplication {
    public static void main(String[] args) {
        SpringApplication.run(BootstrapApplication.class, args);
    }
}
