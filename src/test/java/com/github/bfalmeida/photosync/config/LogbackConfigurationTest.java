package com.github.bfalmeida.photosync.config;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogbackConfigurationTest {

    @Test
    void rootAppenderReferencesAreDefinedOutsideProfiles() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/logback-spring.xml")) {
            assertNotNull(stream, "logback-spring.xml must be on the classpath");
            Document document = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(stream);

            Set<String> definedAppenders = new HashSet<>();
            Set<String> referencedAppenders = new HashSet<>();
            NodeList children = document.getDocumentElement().getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node node = children.item(i);
                if (node.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                Element element = (Element) node;
                if ("appender".equals(element.getTagName())) {
                    definedAppenders.add(element.getAttribute("name"));
                } else if ("root".equals(element.getTagName())) {
                    collectAppenderRefs(element, referencedAppenders);
                }
            }

            assertTrue(definedAppenders.containsAll(referencedAppenders),
                    "Root logger references undefined appenders: " + referencedAppenders);
            assertTrue(definedAppenders.containsAll(Set.of("FILE", "ERROR_FILE")),
                    "File appenders must be defined for all profiles");
        }
    }

    private void collectAppenderRefs(Element root, Set<String> refs) {
        NodeList refsNodes = root.getElementsByTagName("appender-ref");
        for (int i = 0; i < refsNodes.getLength(); i++) {
            refs.add(((Element) refsNodes.item(i)).getAttribute("ref"));
        }
    }
}
