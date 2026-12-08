module prov.template.compiler.test{
    requires tools.jackson.databind;
    requires com.networknt.schema;
    requires junit;
    requires org.apache.commons.io;
    requires prov.model;
    requires prov.notation;
    requires prov.template;
    requires prov.template.compiler;
    requires java.compiler;
    requires com.squareup.javapoet;
    // T49: a JAX-RS resource taking a generated record class, dispatched in memory
    requires jakarta.ws.rs;
    requires resteasy.core;
    requires resteasy.core.spi;

    exports org.openprovenance.prov.template.compiler.test;
    exports org.example.remote;
    exports org.example.local;
    exports org.example;
}