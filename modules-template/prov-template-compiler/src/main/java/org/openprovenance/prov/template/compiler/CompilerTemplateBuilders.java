package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.common.BeanDirection;
import org.openprovenance.prov.template.compiler.common.Constants;
import org.openprovenance.prov.template.compiler.configuration.*;
import org.openprovenance.prov.template.compiler.past.Class;
import org.openprovenance.prov.template.compiler.past.PastFactory;
import org.openprovenance.prov.template.compiler.past.type.ClassName;

import javax.lang.model.element.Modifier;

import java.util.function.Supplier;

import static org.openprovenance.prov.template.compiler.common.Constants.*;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJava;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generatePython;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJavaScript;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.emptyGenerator;
import static org.openprovenance.prov.template.compiler.past.Field.FIELD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;

public class CompilerTemplateBuilders {
    private final CompilerUtil compilerUtil;
    private final PastFactory pastFactory;

    public CompilerTemplateBuilders(ProvFactory pFactory) {
        this.compilerUtil=new CompilerUtil(pFactory);
        this.pastFactory = compilerUtil.getPastFactory();
    }


    SpecificationFile generateTemplateBuilders(TemplatesProjectConfiguration configs, Locations locations, String fileName) {
        StackTraceElement stackTraceElement=compilerUtil.thisMethodAndLine();


        Class pastClass = pastFactory.CLASS(TEMPLATE_BUILDERS)
                .MODIFIERS(Modifier.PUBLIC)
                ;


        String packageName = locations.getFilePackage(configs.name, LOGGER);
        ClassName loggerClass = ClassName.get(LOGGER, packageName);

        for (TemplateCompilerConfig config : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(config)) continue; // T36 (R11): a subtype adds nothing to the server side
            if (!(config instanceof SimpleTemplateCompilerConfig)) continue;

            final String templateNameClass = compilerUtil.templateNameClass(config.name);

            final ClassName className = ClassName.get(templateNameClass, locations.getBeansPackage(config.fullyQualifiedName, BeanDirection.COMMON) );
            pastClass.FIELDS(
                    FIELD(config.name + "Builder", className)
                            .MODIFIERS(Modifier.PUBLIC, Modifier.FINAL)
                            .INITIALIZER(METHOD_CALL(loggerClass,Constants.GENERATED_VAR_PREFIX + config.name)));

        }

        String myPackage = locations.getFilePackage(configs.name, fileName);
        Supplier<Boolean> pythonGenerator = () -> generatePython(pastClass, myPackage, locations, stackTraceElement);
        // T53: the page of the archetype (form2.html) and the enactors use it in JavaScript too
        Supplier<Boolean> jsGenerator = () -> generateJavaScript(pastClass, myPackage, locations, stackTraceElement);
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, myPackage, configs, locations.convertToDirectory(myPackage), stackTraceElement, compilerUtil);
        return new SpecificationFile(javaGenerator, pythonGenerator, jsGenerator, emptyGenerator);

    }


}