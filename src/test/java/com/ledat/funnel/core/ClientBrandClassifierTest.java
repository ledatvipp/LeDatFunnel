package com.ledat.funnel.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientBrandClassifierTest {

    @Test
    void classifiesClientBrandsAndBedrockFlagCleanly() {
        assertEquals("client:bedrock", ClientBrandClassifier.classify("vanilla", true));
        assertEquals("client:bedrock", ClientBrandClassifier.classify("Geyser", false));
        assertEquals("client:lunar", ClientBrandClassifier.classify("lunarclient:v2.16.0", false));
        assertEquals("client:badlion", ClientBrandClassifier.classify("Badlion", false));
        assertEquals("client:feather", ClientBrandClassifier.classify("Feather Fabric", false));
        assertEquals("client:labymod", ClientBrandClassifier.classify("labymod", false));
        assertEquals("client:fabric", ClientBrandClassifier.classify("fabric", false));
        assertEquals("client:forge", ClientBrandClassifier.classify("neoforge", false));
        assertEquals("client:vanilla", ClientBrandClassifier.classify("vanilla", false));
        assertEquals("client:unknown", ClientBrandClassifier.classify("", false));
        assertEquals("client:other", ClientBrandClassifier.classify("custom-launcher", false));
    }
}
