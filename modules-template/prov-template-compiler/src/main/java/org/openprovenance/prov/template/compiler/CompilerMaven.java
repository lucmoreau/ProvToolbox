package org.openprovenance.prov.template.compiler;

import org.apache.maven.model.*;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomBuilder;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.openprovenance.prov.configuration.Configuration;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.configuration.TemplateConfigurationEnum;
import org.openprovenance.prov.template.compiler.configuration.Locations;
import org.openprovenance.prov.template.compiler.configuration.SpecificationFile;
import org.openprovenance.prov.template.compiler.configuration.TemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.past.*;
import org.openprovenance.prov.template.compiler.past.Class;
import org.openprovenance.prov.template.compiler.past.type.ClassName;

import javax.lang.model.element.Modifier;
import java.io.*;
import java.util.List;
import java.util.Properties;
import java.util.function.Supplier;

import static org.openprovenance.prov.template.compiler.common.Constants.TESTER_FILE;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJava;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.emptyGenerator;
import static org.openprovenance.prov.template.compiler.past.BinaryOp.BINARY_OP;
import static org.openprovenance.prov.template.compiler.past.Constant.CONSTANT;
import static org.openprovenance.prov.template.compiler.past.Constant.getNull;
import static org.openprovenance.prov.template.compiler.past.Definition.DEFINITION;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.CONSTRUCTOR_CALL;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.*;

public class CompilerMaven {
    private final ConfigProcessor configProcessor;
    private final CompilerUtil compilerUtil;
    private final PastFactory pastFactory;

    static final ClassName PRINT_STREAM = ClassName.get("PrintStream", "java.io");
    static final ClassName TEST_CASE = ClassName.get("TestCase", "junit.framework");
    static final ClassName INTEROP_FRAMEWORK = ClassName.get("InteropFramework", "org.openprovenance.prov.interop");

    public CompilerMaven(ProvFactory pFactory, ConfigProcessor configProcessor) {
        this.configProcessor = configProcessor;
        this.compilerUtil=new CompilerUtil(pFactory);
        this.pastFactory=compilerUtil.getPastFactory();
    }

    public boolean makeRootPom(TemplatesProjectConfiguration configs, String root_dir, String cli_lib, String l2p_lib) {
        Model model = new Model();
        model.setGroupId(configs.group);
        model.setArtifactId(configs.name);
        model.setVersion(configs.version);
        model.setName(configs.name);
        model.setPackaging("pom");
        model.setDescription(configs.description);
        model.setModelVersion("4.0.0");
        model.addModule(cli_lib);
        model.addModule(l2p_lib);

        addCompilerDeclaration(model);
        addJunitDependency(model);


        try {
            new MavenXpp3Writer().write(new FileWriter(root_dir + "/pom.xml"), model);
            return true;
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }

    }

    public boolean makeSubPom(TemplatesProjectConfiguration configs, String dir, String name, boolean dependencies, boolean jackson, boolean escape) {
        Model model = new Model();
        model.setArtifactId(name);
        model.setName(name);
        model.setPackaging("jar");
        model.setDescription(configs.description + " (" + name + ")");
        Parent parent = new Parent();
        parent.setArtifactId(configs.name);
        parent.setGroupId(configs.group);
        parent.setVersion(configs.version);
        model.setParent(parent);
        model.setModelVersion("4.0.0");

        if (dependencies) {

            addClientBuilderDependency(name.replace("l2p","cli"),configs.group,configs.version, model);

            addProvDependency("prov-model", model);
            addProvDependency("prov-n", model);
            //addProvDependency("prov-json", model);
            addProvDependency("prov-template-compiler", model);
            addProvDependency("prov-interop", model);

        } else if (escape) {
            addProvDependency("prov-model", model);
        }

        if (jackson) {
            addJacksonDependency(model);
        }

        if (!Locations.externalPackagesOf(configs).isEmpty()) {
            addExternalSources(model);
        }

        try {
            new MavenXpp3Writer().write(new FileWriter(dir + "/pom.xml"), model);
            return true;
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }

    }

    public String getProvPackageId() {
        return "org.openprovenance.prov";
    }

    public void addClientBuilderDependency(String artifact, String group, String version, Model model) {
        Dependency dep = new Dependency();
        dep.setArtifactId(artifact);
        dep.setGroupId(group);
        dep.setVersion(version);
        model.addDependency(dep);
    }

    public void addProvDependency(String artifact, Model model) {
        Dependency dep = new Dependency();
        dep.setArtifactId(artifact);
        dep.setGroupId(getProvPackageId());
        dep.setVersion(getProvVersion());
       // dep.setScope("provided");  // NOTE the scope. We need it at compile time to construct the js file. At runtime, we only import the js webjar in the javascript file.
        model.addDependency(dep);
    }

    public void addJunitDependency(Model model) {
        Dependency dep = new Dependency();
        dep.setArtifactId("junit");
        dep.setGroupId("junit");
        dep.setVersion("4.11");
        dep.setScope("test");
        model.addDependency(dep);
    }

    public void addJacksonDependency(Model model) {
        Dependency dep = new Dependency();
        dep.setArtifactId("jackson-databind");
        dep.setGroupId("tools.jackson.core"); // Jackson 3 (was com.fasterxml.jackson.core 2.9.9)
        dep.setVersion("3.2.4");
        dep.setScope("test");
        model.addDependency(dep);
    }

    /**
     * T43: the classes of the external templates are written under {@code src/external/java}; the module compiles them with its own,
     * as it did when they were all in {@code src/main/java}. An application that does not want them leaves that root out, and reads
     * {@code external-packages.txt} to keep them out of the jar it builds: here the backend compiles against this module's jar, so
     * this module's jar keeps them.
     */
    public void addExternalSources(Model model) {
        Build b = model.getBuild();
        if (b == null) {
            b = new Build();
            model.setBuild(b);
        }
        Plugin plugin = null;
        for (Plugin p : b.getPlugins()) {
            if ("build-helper-maven-plugin".equals(p.getArtifactId())) plugin = p;
        }
        if (plugin == null) {
            plugin = new Plugin();
            plugin.setGroupId("org.codehaus.mojo");
            plugin.setArtifactId("build-helper-maven-plugin");
            plugin.setVersion("3.0.0");
            b.addPlugin(plugin);
        }
        Xpp3Dom configuration = new Xpp3Dom("configuration");
        Xpp3Dom sources = new Xpp3Dom("sources");
        Xpp3Dom source = new Xpp3Dom("source");
        source.setValue("${project.basedir}/src/external/java");
        sources.addChild(source);
        configuration.addChild(sources);
        PluginExecution pe = new PluginExecution();
        pe.setId("add-external-sources");
        pe.setPhase("generate-sources");
        pe.addGoal("add-source");
        pe.setConfiguration(configuration);
        plugin.addExecution(pe);
    }

    public SpecificationFile generateTestFile_l2p(TemplatesProjectConfiguration configs, Locations locations, String directory, String fileName) {
        StackTraceElement stackTraceElement = compilerUtil.thisMethodAndLine();

        Class pastClass = pastFactory.CLASS(TESTER_FILE)
                .MODIFIERS(Modifier.PUBLIC)
                .SUPERCLASS(TEST_CASE);

        Method method = METHOD("testMain")
                .commentFileLocation()
                .MODIFIERS(Modifier.PUBLIC)
                .THROWS(PAST_EXCEPTION)
                .RETURNS(VOID);

        // ProvFactory pf = InteropFramework.getDefaultFactory()
        method.BODY(
                DEFINITION(PROV_FACTORY, VARIABLE("pf"),
                        METHOD_CALL(INTEROP_FRAMEWORK, "getDefaultFactory", List.of())));

        for (TemplateCompilerConfig template: configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(template)) continue; // T36 (R11): a subtype adds nothing to the server side
            String bn=compilerUtil.templateNameClass(template.name);
            ClassName templateClass = ClassName.get(bn, template.package_);

            // System.setOut(new java.io.PrintStream("target/" + template.name + ".provn"))
            Expression fileNameExpr = BINARY_OP(
                    BINARY_OP(CONSTANT("target/"), "+", CONSTANT(template.name)),
                    "+",
                    CONSTANT(".provn"));
            method.BODY(
                    METHOD_CALL(SYSTEM, "setOut",
                            CONSTRUCTOR_CALL(PRINT_STREAM, List.of(fileNameExpr))));

            // Bn.main(null)
            method.BODY(
                    METHOD_CALL(templateClass, "main", List.of(getNull())));
        }

        pastClass.METHOD(method);

        String myPackage = configs.root_package;

        // T63: no Python: it uses classes of the server, which exist in Java only
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, myPackage, configs, directory, stackTraceElement, compilerUtil);

        return new SpecificationFile(javaGenerator, emptyGenerator);
    }




    public void addCompilerDeclaration(Model model) {
        Plugin plugin1=new Plugin();
        plugin1.setGroupId("org.apache.maven.plugins");
        plugin1.setArtifactId("maven-compiler-plugin");
        plugin1.setVersion("3.8.1");

        StringBuilder configString1 = new StringBuilder()
                .append("<configuration>")
                .append("<source>1.8</source>")
                .append("<target>1.8</target>")
                .append("</configuration>");

        Plugin plugin2=new Plugin();
        plugin2.setGroupId("org.apache.maven.plugins");
        plugin2.setArtifactId("maven-javadoc-plugin");
        plugin2.setVersion("3.1.1");

        StringBuilder configString2 = new StringBuilder()
                .append("<configuration>")
                .append("<source>1.8</source>")
                .append("</configuration>");

        Xpp3Dom config1 = null;
        Xpp3Dom config2 = null;
        try {
            config1 = Xpp3DomBuilder.build(new StringReader(configString1.toString()));
            config2 = Xpp3DomBuilder.build(new StringReader(configString2.toString()));
        } catch (XmlPullParserException | IOException ex) {
            throw new RuntimeException("Issue creating config for enforcer plugin", ex);
        }

        PluginManagement pm=new PluginManagement();
        pm.addPlugin(plugin1);
        plugin1.setConfiguration(config1);
        pm.addPlugin(plugin2);
        plugin2.setConfiguration(config2);

        Build build=new Build();
        model.setBuild(build);

        build.setPluginManagement(pm);

    }

    public String getProvVersion() {
        return Configuration.toolboxVersion;
    }




}