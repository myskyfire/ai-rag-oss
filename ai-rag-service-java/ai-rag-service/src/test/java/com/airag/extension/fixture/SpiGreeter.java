package com.airag.extension.fixture;

/** 通过 SPI（META-INF/services）发现的外部实现，模拟二开方打成 jar 接入。 */
public class SpiGreeter implements GreeterExtension {
    @Override
    public String type() {
        return "spi-greeter";
    }

    @Override
    public String greet() {
        return "hello from spi";
    }
}
