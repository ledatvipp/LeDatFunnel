package com.ledat.funnel.hook;

import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class DynamicEventBridgeTest {

    public static final class SampleTarget {
        private final String secret = "tutien_ok";
        public int realmValue() {
            return 7;
        }
        public static String staticHello() {
            return "world";
        }
    }

    @Test
    void resolvesMethodHandlesAndFieldsGracefully() throws Throwable {
        Class<?> loaded = DynamicEventBridge.loadClass(
                SampleTarget.class.getClassLoader(), SampleTarget.class.getName());
        assertNotNull(loaded);
        assertNull(DynamicEventBridge.loadClass(SampleTarget.class.getClassLoader(), "com.missing.FakeClass"));

        MethodHandle virtual = DynamicEventBridge.findVirtual(loaded, "realmValue", int.class);
        assertNotNull(virtual);
        assertEquals(7, (int) virtual.invoke(new SampleTarget()));

        MethodHandle staticMh = DynamicEventBridge.findStatic(loaded, "staticHello", String.class);
        assertNotNull(staticMh);
        assertEquals("world", (String) staticMh.invoke());

        Field secretField = DynamicEventBridge.findField(loaded, "secret");
        assertNotNull(secretField);
        assertEquals("tutien_ok", secretField.get(new SampleTarget()));

        assertNull(DynamicEventBridge.findVirtual(loaded, "missingMethod", int.class));
        assertNull(DynamicEventBridge.findField(loaded, "missingField"));
    }
}
