package com.airag.extension.fixture;

import com.airag.extension.ExtensionPoint;

/** 测试用扩展点接口。 */
public interface GreeterExtension extends ExtensionPoint {
    String greet();
}
