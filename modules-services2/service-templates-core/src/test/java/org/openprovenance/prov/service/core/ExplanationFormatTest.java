package org.openprovenance.prov.service.core;

import org.junit.Test;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.template.log2prov.FileBuilder;

import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** T61: the format asked for reaches the explainer, whatever the strategy: it was given to the template-based one only. */
public class ExplanationFormatTest {

    @SuppressWarnings("unchecked")
    private static final CatalogueDispatcherInterface<FileBuilder> NO_CATALOGUE = (CatalogueDispatcherInterface<FileBuilder>)
            Proxy.newProxyInstance(ExplanationFormatTest.class.getClassLoader(), new Class[]{CatalogueDispatcherInterface.class}, (p, m, a) -> null);

    private static TemplateLogic logic(String strategy) {
        return new TemplateService.TemplateLogicWithConfig(new org.openprovenance.prov.vanilla.ProvFactory(), null, null, NO_CATALOGUE, null, null, JsonMapper.builder().build(),
                "/library.json", List.of("plan1", "plan2"), strategy);
    }

    private static void check(XplainerConfig config, int format, String plans) {
        assertEquals("format of " + config, format, config.format_option());
        assertEquals("plans of " + config, plans, config.selected_templates().mkString(","));
    }

    @Test
    public void formatOfEachStrategy() {
        for (int format : new int[]{0, 1}) {
            check(logic(null).makeXplainerConfig(format), format, "plan1,plan2");
            check(logic("template-based").makeXplainerConfig("file-transforming", format), format, "file-transforming");
        }
    }
}
