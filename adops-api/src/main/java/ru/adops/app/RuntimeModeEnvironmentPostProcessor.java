package ru.adops.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/** Validate mode/disabled Flyway and external flags before Spring creates DB/security beans. */
public final class RuntimeModeEnvironmentPostProcessor implements EnvironmentPostProcessor,Ordered {
    @Override public int getOrder(){return Ordered.LOWEST_PRECEDENCE;}
    @Override public void postProcessEnvironment(ConfigurableEnvironment environment,SpringApplication application){new AdopsRuntimeMode(environment);}
}
