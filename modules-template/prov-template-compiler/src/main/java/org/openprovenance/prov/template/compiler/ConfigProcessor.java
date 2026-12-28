package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.template.compiler.privacy.PrivacyPolicy;
import org.openprovenance.prov.template.compiler.privacy.PrivacyRegisterWriter;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.squareup.javapoet.TypeVariableName;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.openprovenance.prov.model.*;
import org.openprovenance.prov.template.compiler.common.BeanDirection;
import org.openprovenance.prov.template.compiler.common.BeanKind;
import org.openprovenance.prov.template.compiler.common.CompilerCommon;
import org.openprovenance.prov.template.compiler.common.Constants;
import org.openprovenance.prov.template.compiler.configuration.*;
import org.openprovenance.prov.template.compiler.expansion.CompilerBuilderInterface;
import org.openprovenance.prov.template.compiler.expansion.CompilerExpansionBuilder;
import org.openprovenance.prov.template.compiler.expansion.RustDocumentWriter;
import org.openprovenance.prov.template.compiler.expansion.CompilerTypeManagement;
import org.openprovenance.prov.template.compiler.expansion.CompilerTypedRecord;
import org.openprovenance.prov.template.compiler.integration.CompilerIntegrator;
import org.openprovenance.prov.template.compiler.sql.CompilerSqlIntegration;
import org.openprovenance.prov.template.descriptors.*;
import org.openprovenance.prov.template.utils.TemplateExtension;
import org.openprovenance.prov.template.utils.TemplateIndexPath;
import org.openprovenance.prov.template.utils.ProvVariables;
import org.openprovenance.prov.template.utils.StatementChecker;
import org.openprovenance.prov.template.utils.VariableChecker;
import tools.jackson.core.JacksonException;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import java.util.stream.Collectors;

import static org.openprovenance.prov.template.compiler.CompilerConfigurations.RECORD_2_RECORD;
import static org.openprovenance.prov.template.compiler.CompilerUtil.u;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.compileRustProject;
import static org.openprovenance.prov.template.compiler.expansion.StatementTypeAction.gensym;


public class ConfigProcessor implements Constants {
    public static final TypeVariableName typeResult = TypeVariableName.get("RESULT");
    public static final TypeVariableName typeOutput = TypeVariableName.get("OUTPUT");
    public static final TypeVariableName typeOut = TypeVariableName.get("OUT");
    public static final TypeVariableName typeIn = TypeVariableName.get("IN");

    public static final TypeVariableName typeT = TypeVariableName.get("T");
    private final ProvFactory pFactory;
    private final CompilerSQL compilerSQL;
    private final boolean debugComment;
    public static final DescriptorUtils descriptorUtils;
    private final CompilerIntegrator compilerIntegrator;
    private final CompilerBuilderInterface compilerBuilderInterface;
    boolean withMain=true; // TODO need to be updatable via command line
    // Jackson 3: built once with the descriptor deserializer (was added to this shared mapper in the constructor)
    private PrivacyPolicy privacyPolicy;

    public static final ObjectMapper objectMapper = new DescriptorUtils().setupDeserializer(JsonMapper.builderWithJackson2Defaults()).build();
    private final CompilerUtil compilerUtil;
    private final CompilerLogger compilerLogger ;
    private final CompilerTemplateBuilders compilerTemplateBuilders ;
    private final CompilerTableConfigurator compilerTableConfigurator;
    private final CompilerTableConfiguratorWithMap compilerTableConfiguratorWithMap ;
    private final CompilerTableConfiguratorForTypes compilerTableConfiguratorForTypes;
    private final CompilerBeanProcessor compilerBeanProcessor;
    private final CompilerSubtype compilerSubtype;
    private final CompilerFlow compilerFlow;
    private final CompilerInputOutputProcessor compilerInputOutputProcessor;
    private final CompilerTemplateInvoker compilerTemplateInvoker;
    private final CompilerBeanCompleter compilerBeanCompleter;
    private final CompilerBeanCompleter2 compilerBeanCompleter2;
    private final CompilerBeanCompleter3 compilerBeanCompleter3;

    private final CompilerBeanCompleter2Composite compilerBeanCompleter2Composite;
    private final CompilerTypeConverter compilerTypeConverter ;
    private final CompilerBeanEnactor compilerBeanEnactor;
    private final CompilerBeanEnactor2 compilerBeanEnactor2 ;
    private final CompilerBeanLocalEnactor2 compilerBeanLocalEnactor2 ;

    private final CompilerBeanEnactor2WithPrincipal compilerBeanEnactor2WP ;
    private final CompilerSqlIntegration compilerSqlIntegration;
    private final CompilerBeanEnactor2Composite compilerBeanEnactor2composite;
    private final CompilerBeanEnactor2CompositeWithPrincipal compilerBeanEnactor2compositeWP;
    private final CompilerQueryInvoker compilerQueryInvoker ;
    private final CompilerQueryInvokerWithPrincipal compilerQueryInvokerWithPrincipal ;
    private final CompilerBeanChecker compilerBeanChecker;
    private final CompilerDelegator compilerDelegator;
    private final CompilerConfigurations compilerConfigurations ;
    private final CompilerCompositeConfigurations compilerCompositeConfigurations ;
    private final CompilerMaven compilerMaven ;
    private final CompilerScript compilerScript   = new CompilerScript(this);
    private final CompilerDocumentation compilerDocumentation ;
    private final CompilerCommon compilerCommon;
    private final CompilerExpansionBuilder compilerExpansionBuilder;
    private final CompilerBuilderInit compilerBuilderInit;
    private final CompilerCatalogueDispatcher compilerCatalogueDispatcher;
    private final CompilerTypeManagement compilerTypeManagement;
    private final CompilerTypedRecord compilerTypedRecord;
    private final CompilerBeanGenerator compilerBeanGenerator;
    private final CompilerProcessor compilerProcessor;
    private final CompilerJsonSchema compilerJsonSchema;
    private final CompilerClientTest compilerClientTest;
    private final CompilerGenerator compilerGenerator;
    private final CompilerBeanMerger compilerBeanMerger;
    private final CompilerBeanHistory compilerBeanHistory;
    private final CompilerIdentifierRegistry compilerIdentifierRegistry;

    static {
        descriptorUtils = new DescriptorUtils();
    }

    private Optional<StatementChecker> statementChecker;


    public ConfigProcessor(ProvFactory pFactory) {
        this.debugComment=true;
        this.pFactory=pFactory;
        this.compilerUtil= new CompilerUtil(pFactory);
        this.compilerTypeConverter=new CompilerTypeConverter(pFactory);
        this.compilerBeanCompleter=new CompilerBeanCompleter(pFactory);
        this.compilerBeanMerger=new CompilerBeanMerger(pFactory);
        this.compilerBeanHistory=new CompilerBeanHistory(pFactory);
        this.compilerSQL=new CompilerSQL(pFactory, "ID");
        this.compilerCommon = new CompilerCommon(pFactory,compilerSQL);
        this.compilerBeanGenerator =new CompilerBeanGenerator(pFactory);
        this.compilerIntegrator=new CompilerIntegrator(pFactory, compilerCommon,compilerBeanGenerator);
        this.compilerTypeManagement= new CompilerTypeManagement(withMain, compilerCommon,pFactory,debugComment);
        this.compilerExpansionBuilder= new CompilerExpansionBuilder(withMain, compilerCommon,pFactory,debugComment,compilerTypeManagement);
        this.compilerBuilderInterface= new CompilerBuilderInterface(pFactory);
        this.compilerTypedRecord = new CompilerTypedRecord(withMain, compilerCommon,pFactory,debugComment);
        this.compilerBuilderInit= new CompilerBuilderInit(pFactory);
        this.compilerBeanChecker= new CompilerBeanChecker(pFactory);
        this.compilerProcessor =new CompilerProcessor(pFactory);
        this.compilerJsonSchema=new CompilerJsonSchema(pFactory);
        this.compilerClientTest =new CompilerClientTest(pFactory);
        this.compilerTemplateInvoker = new CompilerTemplateInvoker(pFactory);
        this.compilerBeanEnactor2 = new CompilerBeanEnactor2(pFactory);
        this.compilerBeanLocalEnactor2 = new CompilerBeanLocalEnactor2(pFactory);
        this.compilerBeanEnactor2WP = new CompilerBeanEnactor2WithPrincipal(pFactory);
        this.compilerBeanEnactor2composite = new CompilerBeanEnactor2Composite(pFactory);
        this.compilerBeanEnactor = new CompilerBeanEnactor(pFactory);
        this.compilerBeanCompleter2 = new CompilerBeanCompleter2(pFactory);
        this.compilerBeanCompleter3 = new CompilerBeanCompleter3(pFactory);
        this.compilerBeanCompleter2Composite  = new CompilerBeanCompleter2Composite(pFactory);
        this.compilerBeanProcessor  = new CompilerBeanProcessor(pFactory);
        this.compilerSubtype        = new CompilerSubtype(pFactory);
        this.compilerFlow           = new CompilerFlow(pFactory, compilerSubtype);
        this.compilerCompositeConfigurations = new CompilerCompositeConfigurations(pFactory);
        this.compilerConfigurations = new CompilerConfigurations(pFactory);
        this.compilerDelegator =  new CompilerDelegator(pFactory);
        this.compilerDocumentation = new CompilerDocumentation(pFactory);
        this.compilerInputOutputProcessor =  new CompilerInputOutputProcessor(pFactory);
        this.compilerLogger = new CompilerLogger(pFactory);
        this.compilerMaven =   new CompilerMaven(pFactory, this);
        this.compilerQueryInvoker = new CompilerQueryInvoker(pFactory);
        this.compilerTableConfigurator =  new CompilerTableConfigurator(pFactory);
        this.compilerTableConfiguratorWithMap = new CompilerTableConfiguratorWithMap(pFactory);
        this.compilerTemplateBuilders = new CompilerTemplateBuilders(pFactory);
        this.compilerTableConfiguratorForTypes = new CompilerTableConfiguratorForTypes(pFactory);
        this.compilerSqlIntegration = new CompilerSqlIntegration(pFactory);
        this.compilerQueryInvokerWithPrincipal = new CompilerQueryInvokerWithPrincipal(pFactory,compilerQueryInvoker);
        this.compilerBeanEnactor2compositeWP = new CompilerBeanEnactor2CompositeWithPrincipal(pFactory);
        this.compilerCatalogueDispatcher=new CompilerCatalogueDispatcher(pFactory);
        this.compilerGenerator=new CompilerGenerator(pFactory);
        this.compilerIdentifierRegistry = new CompilerIdentifierRegistry(pFactory);
    }

    public int processTemplateGenerationConfig(String template_builder, String inputBaseDir, String cbindingsBaseDir, String outputBaseDir, List<String> templatePath, ProvFactory pFactory) {
        TemplatesProjectConfiguration configs;


        try {
            configs = objectMapper.readValue(new File(addBaseDirIfRelative(template_builder, inputBaseDir)), TemplatesProjectConfiguration.class);
            // RS3: the descriptor of this catalogue, collected as its templates are generated
            catalogueDescriptor = new CatalogueDescriptor(compilerUtil, (key, schema) -> compilerQueryInvoker.sqlConversionFor(key, schema, schema.getTemplate()));
            compilerCommon.catalogueDescriptor = catalogueDescriptor;
            compilerExpansionBuilder.rustDocuments.clear();

            // Output directories from the catalogue are relative to the project being
            // generated, not to the current working directory: in a multi-module reactor
            // build the two differ, and cwd-relative resolution would scatter generated
            // code outside the module's target directory.
            if (configs.python_dir != null)     configs.python_dir     = addBaseDirIfRelative(configs.python_dir, outputBaseDir);
            if (configs.javascript_dir != null) configs.javascript_dir = addBaseDirIfRelative(configs.javascript_dir, outputBaseDir);
            if (configs.rust_dir != null)       configs.rust_dir       = addBaseDirIfRelative(configs.rust_dir, outputBaseDir);
            if (configs.script_dir != null)     configs.script_dir     = addBaseDirIfRelative(configs.script_dir, outputBaseDir);
            if (configs.generators != null) {
                for (Generator gen : configs.generators.values()) {
                    if (gen.classpath != null) {
                        gen.classpath = gen.classpath.stream().map(p -> addBaseDirIfRelative(p, outputBaseDir)).collect(Collectors.toList());
                    }
                }
            }

            SpecificationFile.resetTypeCheckCoordinator();
            SpecificationFile.resetCodeGenCoordinator();

            //System.out.println(configs);
            final String root_dir = outputBaseDir + "/" + configs.destination + "/" + configs.name;
            new File(root_dir).mkdirs(); 
            final String cli_lib = configs.name + "_cli";
            final String cli_dir = root_dir + "/" + cli_lib;
            new File(cli_dir).mkdirs(); 
            final String l2p_lib = configs.name + "_l2p";
            final String l2p_dir = root_dir + "/" + l2p_lib;
            new File(l2p_dir).mkdirs();

            final String l2p_src_dir=l2p_dir+"/src/main/java";
            final String l2p_test_src_dir=l2p_dir+"/src/test/java";
            final String cli_src_dir=cli_dir+"/src/main/java";
            final String cli_test_src_dir=cli_dir+"/src/test/java";
            final String cli_webjar_dir=cli_dir+"/src/main/resources/META-INF/resources/webjars/" + configs.name + "_cli/" + configs.version;
            final String cli_webjar_bindings_dir=cli_webjar_dir + "/bindings";
            final String cli_webjar_templates_dir=cli_webjar_dir + "/templates";
            // T43: the classes of the templates that belong to another library are written apart, and listed
            final boolean hasExternal=!Locations.externalPackagesOf(configs).isEmpty();
            final String l2p_external_src_dir=hasExternal ? l2p_dir+"/src/external/java" : null;
            final String cli_external_src_dir=hasExternal ? cli_dir+"/src/external/java" : null;
            new File(l2p_src_dir).mkdirs();
            new File(cli_src_dir).mkdirs();
            new File(l2p_test_src_dir).mkdirs();
            new File(cli_test_src_dir).mkdirs();
            new File(cli_webjar_dir).mkdirs();
            new File(cli_webjar_bindings_dir).mkdirs();
            new File(cli_webjar_templates_dir).mkdirs();

            setupPrivacy(configs, inputBaseDir, cbindingsBaseDir);
            checkSubtypes(configs, cbindingsBaseDir);

            Pair<Map<String, String>, Map<String, String>> packages_shortnames_pair = findAllPackagesInConfigurations(configs, cbindingsBaseDir);
            Map<String, String> packages = packages_shortnames_pair.getLeft();
            Map<String, String> shortNames = packages_shortnames_pair.getRight();

            //System.out.println("++++++++++++++++++++++ Packages: " + objectMapper.writeValueAsString(packages));

            //List<String> templatePath= List.of(templatePathString.split(":"));
            //System.out.println("---> Using template path: " + templatePath);

            checkExternalPackages(configs);
            Locations locations=new Locations(configs, packages, shortNames, templatePath, cli_src_dir, l2p_src_dir, cli_external_src_dir, l2p_external_src_dir);
            if (hasExternal) {
                new File(l2p_external_src_dir).mkdirs();
                new File(cli_external_src_dir).mkdirs();
                writeExternalPackages(root_dir, locations.getExternalPackages());
            }

            if (configs.variableCheck!=null) {
                ProvVariables pv=objectMapper.readValue(new File(addBaseDirIfRelative(configs.variableCheck, inputBaseDir)), ProvVariables.class);
                this.statementChecker=Optional.of(new StatementChecker(new VariableChecker(pv)));
            } else {
                this.statementChecker=Optional.empty();
            }


            for (TemplateCompilerConfig aconfig: configs.templates) {
                if (TemplateConfigurationEnum.isClientSide(aconfig)) continue; // T36 (R11): a subtype adds nothing to the server side
                if (TemplateConfigurationEnum.isSimple(aconfig)) {
                    SimpleTemplateCompilerConfig config=(SimpleTemplateCompilerConfig) aconfig;
                    //config.template=addBaseDirIfRelative(config.template, inputBaseDir); it's no longer a file but a name an index
                    locations.registerCBindings(config.fullyQualifiedName, config.cbindings);
                    config.cbindings =addBaseDirIfRelative(config.cbindings, cbindingsBaseDir);
                    locations.registerLocation(config.fullyQualifiedName,config.template);
                    doGenerateServerForEntry(config, configs, locations, cli_src_dir, l2p_src_dir, pFactory, cli_webjar_dir);
                    FileUtils.copyFileToDirectory(new File(locations.getTemplateLocation(config.template)), new File(cli_webjar_templates_dir));
                    FileUtils.copyFileToDirectory(new File(config.cbindings), new File(cli_webjar_bindings_dir));
                } else {
                    CompositeTemplateCompilerConfig config=(CompositeTemplateCompilerConfig) aconfig;

                    generateCompositeProcessors(configs, locations, config);


                    String composedTemplate=config.consistsOf;
                    List<String> sharing=config.sharing;
                    boolean found=false;
                    //System.out.println("==> Found " + config);
                    for (TemplateCompilerConfig aconfig2: configs.templates) {
                        if (TemplateConfigurationEnum.isClientSide(aconfig2)) continue; // T36 (R11): a subtype adds nothing to the server side
                        if (Objects.equals(aconfig2.fullyQualifiedName, composedTemplate)) {
                            found=true;

                            //System.out.println("==> Found " + aconfig2);
                            SimpleTemplateCompilerConfig sc=(SimpleTemplateCompilerConfig) aconfig2;
                            //sc.template=addBaseDirIfRelative(sc.template, inputBaseDir);
                            sc.cbindings =addBaseDirIfRelative(sc.cbindings, inputBaseDir);
                            SimpleTemplateCompilerConfig sc2=sc.cloneAsInstanceInComposition(config.name, config.fullyQualifiedName, config.sharing);
                            doGenerateServerForEntry(config, sc2, configs, locations, cli_src_dir, l2p_src_dir, cli_webjar_dir);
                        }
                    }
                    if (!found) throw new UnsupportedOperationException("Composite template configuration (" + config.fullyQualifiedName + ") referencing unknown template " + composedTemplate);
                }
            }

            compilerBeanGenerator.generateSimpleConfigsWithVariants(locations, configs);



            if (configs.integrator) {
                SpecificationFile beanChecker3 = compilerBeanChecker.generateBeanChecker(configs, locations, BeanDirection.INPUTS, compilerBeanGenerator.variantTable, BEAN_CHECKER2);
                beanChecker3.save();
            }


            generateJSonSchemaEnd(configs, cli_src_dir);

            generateSQLEnd(configs, cli_src_dir);
            // RS3: the catalogue's descriptor, beside its SQL script; and in the Rust sources, with the link from each bean of inputs to its outputs
            if (configs.sqlFile!=null && catalogueDescriptor!=null && !catalogueDescriptor.isEmpty()) {
                catalogueDescriptor.write(configs, cli_src_dir +"/../resources");
                if (configs.rust_dir!=null) catalogueDescriptor.writeRust(configs, locations, configs.rust_dir, java.nio.file.Path.of(cli_src_dir + "/../resources", configs.sqlFile));
            }
            // DR5: the documents of any template of the catalogue, in Rust
            if (!compilerExpansionBuilder.rustDocuments.isEmpty()) RustDocumentWriter.writeCatalogue(configs.rust_dir, compilerExpansionBuilder.rustDocuments);
            generateDocumentationEnd(configs, cli_src_dir);
            generateTurtleEnd(configs, cli_src_dir);
            generatePrivacyRegister(cli_webjar_dir);


            doGenerateProject(configs, locations, root_dir, cli_lib, l2p_lib, l2p_dir, l2p_src_dir, l2p_test_src_dir, cli_test_src_dir, cli_webjar_dir);

            doGenerateClientAndProject(configs, locations, cli_lib, cli_dir, cli_src_dir);


        } catch (JacksonException | IOException e) {
            e.printStackTrace();
        }
        return 0;
    }

    private void generateCompositeProcessors(TemplatesProjectConfiguration configs, Locations locations, CompositeTemplateCompilerConfig config) {
        TemplateBindingsSchema tbs=new TemplateBindingsSchema();
        tbs.setDocumentation("composite documentation");
        HashMap<String, List<Descriptor>> vars = new LinkedHashMap<>();
        tbs.setVar(vars);
        NameDescriptor e1 = new NameDescriptor();
        e1.setType("xsd:string");
        e1.setInput(InputFieldValue.Optional);
        e1.setOutput(OutputFieldValue.Optional);
        e1.setDocumentation("Name of composee bean");
        NameDescriptor e2 = new NameDescriptor();
        e2.setType("xsd:int");
        e2.setInput(InputFieldValue.Optional);
        e2.setOutput(OutputFieldValue.Optional);
        e2.setDocumentation("Number of composee beans");
        NameDescriptor e3 = new NameDescriptor();
        e3.setType("xsd:string");
        e3.setInput(InputFieldValue.Optional);
        e3.setOutput(OutputFieldValue.Optional);
        e3.setDocumentation("Type of composee beans");


        vars.put("bean",List.of(e1));
        vars.put("count",List.of(e2));
        vars.put("type",List.of(e3));

        if (configs.integrator) {
            compilerProcessor.generateProcessor(configs, locations, config.name, locations.getClientIntegratorPackage(config.fullyQualifiedName),tbs,true,BeanDirection.INPUTS, compilerUtil.processorNameClass(config.name, BeanDirection.INPUTS) + DOT_JAVA_EXTENSION, config.consistsOf).save();
            compilerProcessor.generateProcessor(configs, locations, config.name, locations.getClientIntegratorPackage(config.fullyQualifiedName),tbs,true,BeanDirection.OUTPUTS, compilerUtil.processorNameClass(config.name, BeanDirection.INPUTS) + DOT_JAVA_EXTENSION, config.consistsOf).save();
        }
    }

    private Pair<Map<String, String>,Map<String, String>> findAllPackagesInConfigurations(TemplatesProjectConfiguration configs, String cbindingsBaseDir) {
        Map<String,String> packages=new HashMap<>();
        Map<String,String> shortNames=new HashMap<>();
        packages.put(configs.name, configs.root_package);

        for (TemplateCompilerConfig aconfig: configs.templates) {
            // T36 (Luc, 2026-11-16: "Honour the declared package"): the typed bean, the request and the reply of a subtype are in the subtype's own package
            if (aconfig instanceof SubtypeTemplateCompilerConfig && aconfig.package_ != null) packages.put(aconfig.fullyQualifiedName, aconfig.package_);
            if (TemplateConfigurationEnum.isClientSide(aconfig)) continue; // T36 (R11): a subtype adds nothing to the server side
            shortNames.put(aconfig.fullyQualifiedName, aconfig.name);

            if (TemplateConfigurationEnum.isSimple(aconfig)) {
                SimpleTemplateCompilerConfig config= (SimpleTemplateCompilerConfig) aconfig;
                TemplateBindingsSchema bindingsSchema=compilerUtil.getBindingsSchema(config,cbindingsBaseDir);
                String aPackage = config.package_;
                if (aPackage==null) {
                    packages.put(config.fullyQualifiedName, configs.root_package);
                } else {
                    packages.put(config.fullyQualifiedName, aPackage);
                }
            } else {
                CompositeTemplateCompilerConfig config=(CompositeTemplateCompilerConfig) aconfig;
                String composedTemplate=config.consistsOf;
                boolean found=false;

                for (TemplateCompilerConfig aconfig2: configs.templates) {
                    if (TemplateConfigurationEnum.isClientSide(aconfig2)) continue; // T36 (R11): a subtype adds nothing to the server side
                    if (Objects.equals(aconfig2.fullyQualifiedName, composedTemplate)) {
                        found=true;
                        SimpleTemplateCompilerConfig sc = (SimpleTemplateCompilerConfig) aconfig2;
                        SimpleTemplateCompilerConfig sc2 = sc.cloneAsInstanceInComposition(config.name, sc.fullyQualifiedName, config.sharing);
                        TemplateBindingsSchema bindingsSchema = compilerUtil.getBindingsSchema(sc2,cbindingsBaseDir);
                        String aPackage = sc2.package_;

                        if (aPackage==null) {
                            //packages.put(sc2.fullyQualifiedName, configs.root_package);
                           // packages.put(config.fullyQualifiedName, configs.root_package);

                        } else {
                            //packages.put(sc2.fullyQualifiedName, aPackage);
                           // packages.put(config.fullyQualifiedName, aPackage);

                        }
                    }
                }
                if (!found) throw new UnsupportedOperationException("Composite template (" + config.fullyQualifiedName + ") configuration referencing unknown template " + composedTemplate);

                if (config.package_==null) {
                    packages.put(config.fullyQualifiedName, configs.root_package);
                } else {
                    packages.put(config.fullyQualifiedName, config.package_);
                }
            }
        }
        return Pair.of(packages, shortNames);
    }

    /**
     * T31: builds the catalogue's privacy policy (built-in methods, PrivacyMethod classes, the catalogue's privacy file),
     * makes it the current one, so that every bindings schema read from now on carries its effective annotations, and
     * reads every template's bindings once, so that a refusal stops generation before anything is written.
     */
    /** T36: the generator of the catalogue's subtypes; its PAST classes are kept for tests of the emitters. */
    public CompilerSubtype getCompilerSubtype() {
        return compilerSubtype;
    }

    /** T36 stage 2: refuses an ill-declared {@code subtype} entry of the catalogue; nothing for a catalogue with none. */
    public void checkSubtypes(TemplatesProjectConfiguration configs, String cbindingsBaseDir) {
        compilerSubtype.getCompilerRecord().setRecords(configs.records);   // T49 (H2): the records, before the values that name them
        new SubtypeChecker(compilerUtil, cbindingsBaseDir).check(configs);
        compilerFlow.check(configs, cbindingsBaseDir);   // T36 part E: the flows, read and checked once, before anything is generated
    }

    public CompilerFlow getCompilerFlow() {
        return compilerFlow;
    }

    public PrivacyPolicy setupPrivacy(TemplatesProjectConfiguration configs, String inputBaseDir, String cbindingsBaseDir) {
        File policyFile = configs.privacy == null ? null : new File(addBaseDirIfRelative(configs.privacy, inputBaseDir));
        PrivacyPolicy policy = new PrivacyPolicy(policyFile,
                PrivacyPolicy.languages(configs.python_dir != null, configs.jsweet, configs.rust_dir != null));
        PrivacyPolicy.setCurrent(policy);
        List<String> templates = new ArrayList<>();
        for (TemplateCompilerConfig aconfig : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(aconfig)) continue; // T36 (R11): a subtype adds nothing to the server side
            if (TemplateConfigurationEnum.isSimple(aconfig)) {
                SimpleTemplateCompilerConfig config = (SimpleTemplateCompilerConfig) aconfig;
                // composites resolve a component's bindings against inputBaseDir, simple entries against cbindingsBaseDir
                policy.registerBindings(addBaseDirIfRelative(config.cbindings, cbindingsBaseDir), config.fullyQualifiedName);
                policy.registerBindings(addBaseDirIfRelative(config.cbindings, inputBaseDir), config.fullyQualifiedName);
                templates.add(config.fullyQualifiedName);
            }
        }
        for (TemplateCompilerConfig aconfig : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(aconfig)) continue; // T36 (R11): a subtype adds nothing to the server side
            if (TemplateConfigurationEnum.isSimple(aconfig)) {
                compilerUtil.getBindingsSchema(addBaseDirIfRelative(((SimpleTemplateCompilerConfig) aconfig).cbindings, cbindingsBaseDir));
            }
        }
        policy.checkScopes(templates);
        for (TemplateCompilerConfig aconfig : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(aconfig)) continue; // T36 (R11): a subtype adds nothing to the server side
            if (!TemplateConfigurationEnum.isSimple(aconfig)) {
                CompositeTemplateCompilerConfig composite = (CompositeTemplateCompilerConfig) aconfig;
                policy.checkComposite(composite.fullyQualifiedName, composite.consistsOf, composite.sharing);
            }
        }
        this.privacyPolicy = policy;
        return policy;
    }

    public PrivacyPolicy getPrivacyPolicy() {
        return privacyPolicy;
    }

    static String addBaseDirIfRelative(String template_builder, String baseDir) {
        if (template_builder.startsWith("/")) return template_builder;
        return baseDir + "/" + template_builder;
    }

    public Set<String> getReferencedSqlTables() {
        return referencedSqlTables;
    }

    private Set<String> referencedSqlTables=new HashSet<>();

    public void findSqlTableReferences(TemplateBindingsSchema config) {
        Map<String, List<Descriptor>> vars=config.getVar();
        for (String var: vars.keySet()) {
            List<Descriptor> descriptors=vars.get(var);
            if (descriptors==null) continue;
            for (Descriptor descriptor: descriptors) {
                if (descriptor instanceof NameDescriptor) {
                    NameDescriptor nd=(NameDescriptor) descriptor;
                    if (nd.getTable()!=null) {
                        referencedSqlTables.add(nd.getTable());
                    }
                }
            }
        }
    }


    public void generateJSonSchemaEnd(TemplatesProjectConfiguration configs, String cli_src_dir) {
        if (configs.jsonschema!=null) {
            // T36 (stage 5): the schema of each subtype's typed bean, beside the templates'
            for (SubtypeTemplateCompilerConfig st : CompilerSubtype.subtypes(configs)) {
                compilerJsonSchema.generateSubtypeJSonSchema(st, compilerUtil.getBindingsSchema(CompilerSubtype.refined(configs, st)), "#/definitions/");
                compilerJsonSchema.generateMessageJSonSchemas(st, compilerUtil.getBindingsSchema(CompilerSubtype.refined(configs, st)), "#/definitions/");
            }
            compilerJsonSchema.generateJSonSchemaEnd(configs.jsonschema, cli_src_dir +"/../resources");
        }
    }

    /** T36 (stage 5): the Turtle file of the catalogue, when it names one. */
    public void generateTurtleEnd(TemplatesProjectConfiguration configs, String cli_src_dir) {
        if (configs.turtle!=null) new CompilerTurtle(compilerUtil).generateTurtle(configs, cli_src_dir +"/../resources", compilerFlow.getModels());
    }

    /** RS3: the descriptor of the catalogue being compiled. */
    private CatalogueDescriptor catalogueDescriptor;

    public void generateSQLEnd(TemplatesProjectConfiguration configs, String cli_src_dir) {
        if (configs.sqlFile!=null) compilerSQL.generateSQLEnd(configs.sqlFile, cli_src_dir +"/../resources", getReferencedSqlTables());
    }

    /**
     * T31 (R12): the privacy register, the audit record of the catalogue's data-protection annotations, written at
     * generation beside the documentation in the client's webjar ({@code html/privacy-register.json} and {@code .html}),
     * and only when at least one variable of the catalogue is annotated, declared or added.
     */
    public void generatePrivacyRegister(String cli_webjar_dir) {
        if (privacyPolicy == null || privacyPolicy.register().isEmpty()) return;
        String dir = cli_webjar_dir + "/html";
        new File(dir).mkdirs();
        try {
            new PrivacyRegisterWriter().write(privacyPolicy.register(), new File(dir));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void generateDocumentationEnd(TemplatesProjectConfiguration configs, String cli_webjar_dir) {
        if (configs.documentation!=null) compilerDocumentation.generateDocumentationEnd(configs,cli_webjar_dir, compilerFlow.getModels());
    }

    public void doGenerateProject(TemplatesProjectConfiguration configs, Locations locations, String root_dir, String cli_lib, String l2p_lib, String l2p_dir, String l2p_src_dir, String l2p_test_src_dir, String cli_test_src_dir, String cli_webjar_dir) {
        final String init_dir= l2p_src_dir + "/" + configs.root_package.replace('.', '/') + "/";
        final String l2p_test_dir= l2p_test_src_dir + "/" + configs.root_package.replace('.', '/') + "/";
        final String cli_test_dir= cli_test_src_dir + "/" + configs.root_package.replace('.', '/') + "/";


        SpecificationFile init=compilerBuilderInit.generateInitializer(configs, locations, init_dir, INIT);
        init.save();

        SpecificationFile catalogueDispatcher=compilerCatalogueDispatcher.generateCatalogueDispatcher(configs, getInputOutputMaps(), getUniqueMap(), locations, init_dir, CATALOGUE_DISPATCHER);
        catalogueDispatcher.save();



        SpecificationFile testfile=compilerMaven.generateTestFile_l2p(configs, locations, l2p_test_dir, TESTER_FILE+ DOT_JAVA_EXTENSION);
        testfile.save();

        compilerMaven.makeRootPom(configs, root_dir, cli_lib, l2p_lib);
        compilerMaven.makeSubPom(configs, l2p_dir, l2p_lib, true, false, false, false);

        SpecificationFile testfile2= compilerClientTest.generateTestFile_cli(configs, locations, cli_test_dir, TESTER_FILE+ DOT_JAVA_EXTENSION);
        testfile2.save();

    }

    public void doGenerateClientAndProject(TemplatesProjectConfiguration configs, Locations locations, String cli_lib, String cli_dir, String cli_src_dir) {


        final String openprovenance_dir= cli_src_dir + "/" + CLIENT_PACKAGE.replace('.', '/') + "/";


        // T36 (stage 3): the typed beans of the catalogue's subtypes and their dispatcher; nothing for a catalogue without subtype.
        // Generated before the project's POM is written, which needs prov-model (JsonText) when there is one.
        // T49 (H2): the catalogue's records, which typed beans, requests and replies may have as values
        for (SpecificationFile record : compilerSubtype.getCompilerRecord().generateRecords(configs, locations)) record.save();
        for (SpecificationFile typedBean : compilerSubtype.generateTypedBeans(configs, locations)) typedBean.save();
        // T36 part D: the request and the reply of each subtype that has a value with a performative
        for (SpecificationFile message : compilerSubtype.generateRequestReplyClasses(configs, locations)) message.save();
        SpecificationFile subtypes = compilerSubtype.generateDispatcher(configs, locations, SUBTYPES);
        if (subtypes != null) subtypes.save();
        // T36 part E: the flows (checked with the subtypes)
        for (SpecificationFile flow : compilerFlow.generateFlows(configs, locations)) flow.save();

        compilerMaven.makeSubPom(configs, cli_dir, cli_lib, false, configs.jsweet, true,
                compilerCommon.getFoundEscape() || compilerCommon.getFoundPrivacy() || compilerSubtype.foundSubtype() || compilerSubtype.getCompilerRecord().foundRecord()); // T31 (R16): Pseudonyms is in prov-model; T36: so is JsonText
        compilerMaven.makeSubPomJweet(configs, cli_dir, cli_lib, configs.jsweet);


        SpecificationFile logger=compilerLogger.generateLogger(configs, locations, LOGGER + DOT_JAVA_EXTENSION, getInputOutputMaps());
        logger.save();

        for (String aPackage : compilerCommon.getCsvTextPackages()) {
            writeCsvText(locations.convertToDirectory(cli_src_dir, aPackage), aPackage, "java");
            if (configs.python_dir != null) writeCsvText(configs.python_dir + "/" + aPackage.replace('.', '/'), aPackage, "py");
            if (configs.javascript_dir != null) writeCsvText(configs.javascript_dir + "/" + aPackage.replace('.', '/'), aPackage, "js");
        }

        SpecificationFile intface=compilerLogger.generateBuilderInterface(configs, openprovenance_dir, locations, BUILDER_INTERFACE );
        intface.save();

        SpecificationFile intface2=compilerLogger.generateLoggerInterface(configs, openprovenance_dir, locations,LOGGER_INTERFACE );
        intface2.save();

        exportMiscFiles(configs, cli_dir, cli_lib);

        compilerScript.generateScript(configs);

        SpecificationFile templateBuilders=compilerTemplateBuilders.generateTemplateBuilders(configs, locations, TEMPLATE_BUILDERS);
        templateBuilders.save();


        SpecificationFile tableConfigurator=compilerTableConfigurator.generateTableConfigurator(configs, locations);
        tableConfigurator.save();


        SpecificationFile tableConfigurator2=compilerTableConfigurator.generateCompositeTableConfigurator(configs, locations);
        tableConfigurator2.save();

        SpecificationFile beanProcessor=compilerBeanProcessor.generateBeanProcessor(configs, locations, BEAN_PROCESSOR);
        beanProcessor.save();

        //String integrator_package = locations.getBeansPackage(configs.name, BeanDirection.OUTPUTS);
        String integrator_package = locations.getFilePackage(configs.name, INPUT_OUTPUT_PROCESSOR);
        String integrator_dir=locations.convertToDirectory(integrator_package);


        SpecificationFile beanCompleter=compilerBeanCompleter.generateBeanCompleter(configs, locations, BEAN_COMPLETER);
        beanCompleter.save();

        SpecificationFile getterInterface=compilerBeanCompleter.generateGetterInterface(configs, locations, GETTER);
        getterInterface.save();



        if (configs.integrator) {
            SpecificationFile inputOutputProcessor=compilerInputOutputProcessor.generateInputOutputProcessor(configs, locations, integrator_package, CompilerInputOutputProcessor.ProcessorType.INPUT_OUTPUT,integrator_dir, INPUT_OUTPUT_PROCESSOR + DOT_JAVA_EXTENSION);
            inputOutputProcessor.save();

            SpecificationFile inputProcessor=compilerInputOutputProcessor.generateInputOutputProcessor(configs, locations, integrator_package, CompilerInputOutputProcessor.ProcessorType.INPUT, integrator_dir, INPUT_PROCESSOR + DOT_JAVA_EXTENSION);
            inputProcessor.save();

            SpecificationFile outputProcessor=compilerInputOutputProcessor.generateInputOutputProcessor(configs, locations, integrator_package, CompilerInputOutputProcessor.ProcessorType.OUTPUT, integrator_dir, OUTPUT_PROCESSOR + DOT_JAVA_EXTENSION);
            outputProcessor.save();

            SpecificationFile beanMerger=compilerBeanMerger.generateBeanMerger(configs, locations, BEAN_MERGER);
            beanMerger.save();

            SpecificationFile beanHistory=compilerBeanHistory.generateBeanHistory(configs, locations, BEAN_HISTORY);
            beanHistory.save();

            SpecificationFile identifierRegistry=compilerIdentifierRegistry.generateIdentifierRegistry(configs, locations, IDENTIFIER_REGISTRY);
            identifierRegistry.save();

            SpecificationFile templateInvoker = compilerTemplateInvoker.generateTemplateInvoker(configs, locations, TEMPLATE_INVOKER);
            templateInvoker.save();

            SpecificationFile beanCompleter2 = compilerBeanCompleter2.generateBeanCompleter2(configs, locations, BEAN_COMPLETER2);
            beanCompleter2.save();

            SpecificationFile beanCompleter3 = compilerBeanCompleter3.generateBeanCompleter3(configs, locations, BEAN_COMPLETER3);
            beanCompleter3.save();

            SpecificationFile beanCompleter2Composite = compilerBeanCompleter2Composite.generateBeanCompleter2Composite(configs, locations, BEAN_COMPLETER2_COMPOSITE);
            beanCompleter2Composite.save();

            SpecificationFile beanEnactor2 = compilerBeanEnactor2.generateBeanEnactor2(configs, locations, BEAN_ENACTOR2);
            beanEnactor2.save();

            SpecificationFile beanEnactorImplementation = compilerBeanEnactor2.generateBeanEnactorImplementation(configs, locations, ENACTOR_IMPLEMENTATION);
            beanEnactorImplementation.save();

            SpecificationFile beanLocalEnactor2 = compilerBeanLocalEnactor2.generateBeanLocalEnactor2(configs, locations, BEAN_LOCAL_ENACTOR2);
            beanLocalEnactor2.save();
            SpecificationFile beanEnactor2WP = compilerBeanEnactor2WP.generateBeanEnactor2WithPrincipal(configs, locations, BEAN_ENACTOR2_WP);
            beanEnactor2WP.save();
            SpecificationFile enactorImplmentation4 = compilerBeanEnactor2WP.generateEnactorImplmentation4(configs, locations, ENACTOR_IMPLEMENTATION4);
            enactorImplmentation4.save();

            SpecificationFile beanEnactor2Composite = compilerBeanEnactor2composite.generateBeanEnactor2Composite(configs, locations, BEAN_ENACTOR2_COMPOSITE);
            beanEnactor2Composite.save();

            SpecificationFile beanEnactor2CompositeWP = compilerBeanEnactor2compositeWP.generateBeanEnactor2CompositeWithPrincipal(configs, locations, BEAN_ENACTOR2_COMPOSITE_WP);
            beanEnactor2CompositeWP.save();

            SpecificationFile queryComposer3 = compilerQueryInvoker.generateQueryInvoker(configs, locations, false, QUERY_INVOKER2);
            queryComposer3.save();

            SpecificationFile queryComposerWP= compilerQueryInvokerWithPrincipal.generateQueryInvokerWithPrincipal(configs, locations, QUERY_INVOKER2WP );
            queryComposerWP.save();

            if (configs.sqlFile!=null) {
                SpecificationFile generateSqlIntegration_beanCompleter = compilerSqlIntegration.generateSqlIntegration_BeanCompleter(configs, locations, SQL_BEAN_COMPLETER);
                generateSqlIntegration_beanCompleter.save();

                SpecificationFile generateSqlIntegration_compositeBeanCompleter = compilerSqlIntegration.generateSqlIntegration_CompositeBeanCompleter(configs, locations, SQL_BEAN_COMPLETER_COMPOSITE);
                generateSqlIntegration_compositeBeanCompleter.save();

                SpecificationFile generateSqlIntegration_beanCompleter3 = compilerSqlIntegration.generateSqlIntegration_BeanCompleter3(configs, locations, SQL_BEAN_COMPLETER3);
                generateSqlIntegration_beanCompleter3.save();
                SpecificationFile generateSqlIntegration_beanCompleter4 = compilerSqlIntegration.generateSqlIntegration_BeanCompleter4(configs, locations, SQL_BEAN_COMPLETER4);
                generateSqlIntegration_beanCompleter4.save();

                SpecificationFile generateSqlIntegration_enactorImplementation = compilerSqlIntegration.generateSqlIntegration_EnactorImplementation(configs, locations, SQL_ENACTOR_IMPLEMENTATION);
                generateSqlIntegration_enactorImplementation.save();

                SpecificationFile generateSqlIntegration_enactorImplementation3 = compilerSqlIntegration.generateSqlIntegration_IntegratorEnactorImplementation(configs, locations, SQL_ENACTOR_IMPLEMENTATION3);
                generateSqlIntegration_enactorImplementation3.save();

                SpecificationFile generateSqlIntegration_enactorImplementation4 = compilerSqlIntegration.generateSqlIntegration_IntegratorEnactorImplementation4(configs, locations, SQL_ENACTOR_IMPLEMENTATION4);
                generateSqlIntegration_enactorImplementation4.save();

                SpecificationFile generateSqlIntegration_beanEnactorImplementation = compilerSqlIntegration.generateSqlIntegration_CompositeEnactorImplementation(configs, locations, SQL_ENACTOR_COMPOSITE_IMPLEMENTATION);
                generateSqlIntegration_beanEnactorImplementation.save();

                SpecificationFile generateSqlIntegration_compositeBeanEnactor = compilerSqlIntegration.generateSqlIntegration_CompositeBeanEnactor(configs, locations, SQL_BEAN_COMPOSITE_ENACTOR);
                generateSqlIntegration_compositeBeanEnactor.save();

                SpecificationFile generateSqlIntegration_beanEnactor = compilerSqlIntegration.generateSqlIntegration_BeanEnactor(configs, locations, SQL_BEAN_ENACTOR);
                generateSqlIntegration_beanEnactor.save();

                SpecificationFile generateSqlIntegration_beanEnactor3 = compilerSqlIntegration.generateSqlIntegration_BeanEnactor3(configs, locations, SQL_BEAN_ENACTOR3);
                generateSqlIntegration_beanEnactor3.save();
                SpecificationFile generateSqlIntegration_beanEnactor4 = compilerSqlIntegration.generateSqlIntegration_BeanEnactor4(configs, locations, SQL_BEAN_ENACTOR4);
                generateSqlIntegration_beanEnactor4.save();

                SpecificationFile generateSqlIntegration_compositeEnactorImplementation3 = compilerSqlIntegration.generateSqlIntegration_CompositeEnactorImplementation3(configs, locations, SQL_ENACTOR_COMPOSITE_IMPLEMENTATION_3);
                generateSqlIntegration_compositeEnactorImplementation3.save();

                SpecificationFile generateSqlIntegration_compositeEnactorImplementation4 = compilerSqlIntegration.generateSqlIntegration_CompositeEnactorImplementation4(configs, locations, SQL_ENACTOR_COMPOSITE_IMPLEMENTATION_4);
                generateSqlIntegration_compositeEnactorImplementation4.save();


                SpecificationFile generatedSqlIntegration_compositeBeanCompleter3 = compilerSqlIntegration.generateSqlIntegration_CompositeBeanCompleter3(configs, locations, SQL_BEAN_COMPOSITE_COMPLETER_3);
                generatedSqlIntegration_compositeBeanCompleter3.save();

                SpecificationFile generatedSqlIntegration_compositeBeanCompleter4 = compilerSqlIntegration.generateSqlIntegration_CompositeBeanCompleter4(configs, locations, SQL_BEAN_COMPOSITE_COMPLETER_4);
                generatedSqlIntegration_compositeBeanCompleter4.save();

                SpecificationFile generateSqlIntegration_compositeBeanEnactor3 = compilerSqlIntegration.generateSqlIntegration_CompositeBeanEnactor3(configs, locations, SQL_BEAN_COMPOSITE_ENACTOR_3);
                generateSqlIntegration_compositeBeanEnactor3.save();

                SpecificationFile generateSqlIntegration_compositeBeanEnactor4 = compilerSqlIntegration.generateSqlIntegration_CompositeBeanEnactor4(configs, locations, SQL_BEAN_COMPOSITE_ENACTOR_4);
                generateSqlIntegration_compositeBeanEnactor4.save();

                SpecificationFile generatedSqlIntegration_compositeEnactorConfigurator3 = compilerSqlIntegration.generateSqlIntegration_CompositeEnactorConfigurator3(configs, locations, SQL_ENACTOR_COMPOSITE_CONFIGURATOR_3);
                generatedSqlIntegration_compositeEnactorConfigurator3.save();

                SpecificationFile generatedSqlIntegration_compositeEnactorConfigurator4 = compilerSqlIntegration.generateSqlIntegration_CompositeEnactorConfigurator4(configs, locations, SQL_ENACTOR_COMPOSITE_CONFIGURATOR_4);
                generatedSqlIntegration_compositeEnactorConfigurator4.save();

                SpecificationFile generatedSqlIntegration_enactorConfigurator3 = compilerSqlIntegration.generateSqlIntegration_EnactorConfigurator3(configs, locations, SQL_ENACTOR_CONFIGURATOR3);
                generatedSqlIntegration_enactorConfigurator3.save();

                SpecificationFile generatedSqlIntegration_enactorConfigurator4 = compilerSqlIntegration.generateSqlIntegration_EnactorConfigurator4(configs, locations, SQL_ENACTOR_CONFIGURATOR4);
                generatedSqlIntegration_enactorConfigurator4.save();
            }
        }

        SpecificationFile typeConverter=compilerTypeConverter.generateTypeConverter(configs, locations, TYPE_CONVERTER);
        typeConverter.save();
        SpecificationFile typedGetter=compilerTypeConverter.generateTypedGetterInterface(configs, locations, TYPED_GETTER);
        typedGetter.save();


        SpecificationFile beanEnactor=compilerBeanEnactor.generateBeanEnactor(configs, locations, BEAN_ENACTOR);
        beanEnactor.save();
        SpecificationFile enactorImplementationInterface=compilerBeanEnactor.generateEnactorImplementationInterface(configs, locations, ENACTOR_IMPLEMENTATION1);
        enactorImplementationInterface.save();


        SpecificationFile queryComposer= compilerQueryInvoker.generateQueryInvoker(configs, locations, true, QUERY_INVOKER );
        queryComposer.save();

        SpecificationFile beanChecker= compilerBeanChecker.generateBeanChecker(configs, locations, BeanDirection.COMMON, null, BEAN_CHECKER);
        beanChecker.save();

        SpecificationFile beanDelegator= compilerDelegator.generateDelegator(configs, locations, DELEGATOR );
        beanDelegator.save();

        if (configs.sqlFile!=null) {
            SpecificationFile configurationSql = compilerConfigurations.generateSqlConfigurator(configs, SQL_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,SQL_CONFIGURATOR)), SQL_CONFIGURATOR + DOT_JAVA_EXTENSION);
            configurationSql.save();
        }

        SpecificationFile configurationPropertyOrder= compilerConfigurations.generatePropertyOrderConfigurator(configs,PROPERTY_ORDER_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,PROPERTY_ORDER_CONFIGURATOR)), PROPERTY_ORDER_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationPropertyOrder.save();


        SpecificationFile configurationSemanticType= compilerConfigurations.generateSemanticTypeConfigurator(configs,SEMANTIC_TYPE_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,SEMANTIC_TYPE_CONFIGURATOR)), SEMANTIC_TYPE_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationSemanticType.save();


        SpecificationFile configurationRelation0= compilerConfigurations.generateRelation0Configurator(configs,RELATION0_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,RELATION0_CONFIGURATOR)), RELATION0_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationRelation0.save();

        SpecificationFile configurationRelation= compilerConfigurations.generateRelationConfigurator(configs,RELATION_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,RELATION_CONFIGURATOR)), RELATION_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationRelation.save();

        SpecificationFile configurationBuilderProcessor= compilerConfigurations.generateBuilderProcessorConfigurator(configs,BUILDER_PROCESSOR_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,BUILDER_PROCESSOR_CONFIGURATOR)), BUILDER_PROCESSOR_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationBuilderProcessor.save();

        SpecificationFile configurationObjectRecordMaker= compilerConfigurations.generateObjectRecordMakerConfigurator(configs,OBJECT_RECORD_MAKER_CONFIGURATOR, locations, locations.convertToBackendDirectory(locations.getFilePackage(configs.name,OBJECT_RECORD_MAKER_CONFIGURATOR)), OBJECT_RECORD_MAKER_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationObjectRecordMaker.save();

        SpecificationFile configurationCsv= compilerConfigurations.generateCsvConfigurator(configs,CSV_CONFIGURATOR, locations,locations.convertToDirectory(locations.getFilePackage(configs.name,CSV_CONFIGURATOR)), CSV_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationCsv.save();

        SpecificationFile configurationCsv2= compilerConfigurations.generateCsvConfigurator2(configs, CSV_CONFIGURATOR_4_BEANS, locations,locations.convertToDirectory(locations.getFilePackage(configs.name, CSV_CONFIGURATOR_4_BEANS)), CSV_CONFIGURATOR_4_BEANS + DOT_JAVA_EXTENSION);
        configurationCsv2.save();

        SpecificationFile configurationBuilder= compilerConfigurations.generateBuilderConfigurator(configs,BUILDER_CONFIGURATOR, locations,locations.convertToDirectory(locations.getFilePackage(configs.name,BUILDER_CONFIGURATOR)), BUILDER_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationBuilder.save();

        if (configs.sqlFile!=null) {
            SpecificationFile configurationSqlInsert = compilerConfigurations.generateSqlInsertConfigurator(configs, SQL_INSERT_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,SQL_INSERT_CONFIGURATOR)), SQL_INSERT_CONFIGURATOR + DOT_JAVA_EXTENSION);
            configurationSqlInsert.save();
        }

        SpecificationFile configurationConverter= compilerConfigurations.generateConverterConfigurator(configs,CONVERTER_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,CONVERTER_CONFIGURATOR)), CONVERTER_CONFIGURATOR + DOT_JAVA_EXTENSION);
        configurationConverter.save();

        SpecificationFile record2recordConverter= compilerConfigurations.generateRecord2RecordConfiguration(configs,RECORD_2_RECORD_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,RECORD_2_RECORD_CONFIGURATOR)), RECORD_2_RECORD_CONFIGURATOR + DOT_JAVA_EXTENSION);
        record2recordConverter.save();

        if (configs.integrator) {
            SpecificationFile configurationInputPropertyOrder = compilerConfigurations.generateInputsConfigurator(configs, INPUTS_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,INPUTS_CONFIGURATOR)), INPUTS_CONFIGURATOR + DOT_JAVA_EXTENSION);
            configurationInputPropertyOrder.save();

            SpecificationFile configurationCsv3= compilerConfigurations.generateCsvConfiguratorOutput(configs, CSV_CONFIGURATOR_4_OUTPUTS, locations,locations.convertToDirectory(locations.getFilePackage(configs.name, CSV_CONFIGURATOR_4_OUTPUTS)), CSV_CONFIGURATOR_4_OUTPUTS + DOT_JAVA_EXTENSION);
            configurationCsv3.save();


            SpecificationFile configurationOutputPropertyOrder = compilerConfigurations.generateOutputsConfigurator(configs, OUTPUTS_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,OUTPUTS_CONFIGURATOR)), OUTPUTS_CONFIGURATOR + DOT_JAVA_EXTENSION);
            configurationOutputPropertyOrder.save();

            SpecificationFile configurationEnactor= compilerConfigurations.generateEnactorConfigurator(configs,ENACTOR_CONFIGURATOR, locations, locations.convertToDirectory(locations.getFilePackage(configs.name,ENACTOR_CONFIGURATOR)), ENACTOR_CONFIGURATOR + DOT_JAVA_EXTENSION);
            configurationEnactor.save();

            SpecificationFile configurationEnactor2= compilerConfigurations.generateEnactorConfigurator2(configs, ENACTOR_CONFIGURATOR2, locations.getBeansPackage(configs.name, BeanDirection.INPUTS), locations, locations.convertToDirectory(locations.getFilePackage(configs.name,ENACTOR_CONFIGURATOR2)), ENACTOR_CONFIGURATOR2 + DOT_JAVA_EXTENSION);
            configurationEnactor2.save();

            SpecificationFile compositeConfigurationEnactor2= compilerCompositeConfigurations.generateCompositeEnactorConfigurator2(configs, locations, ENACTOR_CONFIGURATOR_COMPOSITE_2);
            compositeConfigurationEnactor2.save();

            SpecificationFile csvConfigurator4OutputsComposite= compilerCompositeConfigurations.generateCsvConfigurator4OutputsComposite(configs, locations, CSV_CONFIGURATOR_4_OUTPUTS_COMPOSITE);
            csvConfigurator4OutputsComposite.save();
        }

        SpecificationFile compositeConfigurationEnactor= compilerCompositeConfigurations.generateCompositeEnactorConfigurator(configs, locations, ENACTOR_CONFIGURATOR_COMPOSITE);
        compositeConfigurationEnactor.save();

        if (configs.generators!=null) {
            for (String key: configs.generators.keySet()) {
                Generator gen=configs.generators.get(key);
                String clazz=gen.clazz;
                List<String> classpath=gen.classpath;
                Map<String, Object> parameters=gen.parameters;
                System.out.println("################## Generating code for generator " + key + " with class " + clazz);
                SpecificationFile generator = compilerGenerator.generateGenerator(configs, locations, key, clazz, classpath, parameters);
                generator.save();
            }
        }

        SpecificationFile.finalizeTypeChecking();
        System.out.println("################## Type Checking done, now generating code...");

        SpecificationFile.finalizeCodeGeneration();

        // T53: the runtime of the generated JavaScript, and the bundle that a page loads
        if (configs.javascript_dir != null) {
            org.openprovenance.prov.template.compiler.past.emitter.JavaScriptBundle.write(configs.javascript_dir);
        }

        if (configs.rust_crate != null) {   // RS2: a library crate of this catalogue, where rust_dir says; cargo is not run
            org.openprovenance.prov.template.compiler.past.emitter.RustProjectGenerator.writeLibraryCrate(configs.rust_dir, configs.rust_crate, configs.version, configs.rust_store_api, configs.rust_prov_model, configs.rust_store_server);
        } else {
            compileRustProject(configs.rust_dir, configs.name,configs.version);
        }

    }



    private void exportMiscFiles(TemplatesProjectConfiguration configs, String cli_dir, String cli_lib) {
        if (configs.jsweet) {
            InputStream is=getClass().getResourceAsStream("/js/TemplateManager.js");
            String targetLocation= cli_dir+"/src/main/js";
            try {
                FileUtils.copyToFile(is, new File (targetLocation+"/TemplateManager.js"));
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        InputStream is=getClass().getResourceAsStream("/css/provtemplate.css");
        String targetLocation= cli_dir+"/src/main/css";
        try {
            FileUtils.copyToFile(is, new File (targetLocation+"/provtemplate.css"));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }


    public TemplateBindingsSchema getBindingsSchema(String location) {
        return compilerUtil.getBindingsSchema(location);
    }


    /**
     * T43: a template that is not external may not write into the package of one that is, since its classes would be written
     * with the other library's and left out with them.
     */
    static void checkExternalPackages(TemplatesProjectConfiguration configs) {
        List<String> external=Locations.externalPackagesOf(configs);
        if (external.isEmpty()) return;
        for (String p: external) {
            if (configs.root_package != null && (configs.root_package.equals(p) || configs.root_package.startsWith(p + "."))) {
                throw new IllegalArgumentException("the catalogue's root package " + configs.root_package + " is inside the package " + p + " of an external template (T43)");
            }
        }
        for (TemplateCompilerConfig t: configs.templates) {
            if (t.external || t.package_==null) continue;
            for (String p: external) {
                if (t.package_.equals(p) || t.package_.startsWith(p + ".")) {
                    throw new IllegalArgumentException("template " + t.fullyQualifiedName + " is in package " + t.package_
                            + ", which is inside the package " + p + " of an external template (T43): mark it external, or give it another package");
                }
            }
        }
    }

    /** T43: one package per line, as a directory ('com/provmind/chron'), for the application to read when it packages its own jar. */
    static void writeExternalPackages(String root_dir, List<String> packages) {
        try {
            java.nio.file.Files.writeString(new File(root_dir, "external-packages.txt").toPath(),
                    packages.stream().map(p -> p.replace('.', '/') + "\n").collect(java.util.stream.Collectors.joining()));
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Document readTemplateFromLibraryPath(SimpleTemplateCompilerConfig config, TemplateIndexPath libraryPath, Locations locations)  {
        //Document document = compilerUtil.readDocumentFromFile(config.template);
        try {
            String absolutePath = libraryPath.getStrict(config.template, TemplateExtension.preferredExtensions());
            Document document = compilerUtil.readDocumentFromFile(absolutePath);
            locations.registerLocation(config.template, absolutePath);
            locations.registerTemplate(config.fullyQualifiedName, config.template);

            statementChecker.ifPresent(sc -> new ProvUtilities().forAllStatementOrBundle(document.getStatementOrBundle(), sc));
            return document;
        } catch (ClassNotFoundException | NoSuchMethodException | InstantiationException | IllegalAccessException |
                 InvocationTargetException | FileNotFoundException e) {
            throw new RuntimeException(e);
        }

    }

    public void doGenerateServerForEntry(SimpleTemplateCompilerConfig config, TemplatesProjectConfiguration configs, Locations locations, String cli_src_dir, String l2p_src_dir, ProvFactory pFactory, String cli_webjar_dir) {
        TemplateBindingsSchema bindingsSchema=compilerUtil.getBindingsSchema(config);

        findSqlTableReferences(bindingsSchema);

        Document doc;
        try {
            doc = readTemplateFromLibraryPath(config,locations.getTemplateLibraryPath(), locations);
            generate(doc, locations, config.name, config.fullyQualifiedName, config.package_, cli_src_dir, l2p_src_dir, "resource", configs.jsonschema, configs.documentation, bindingsSchema, configs.sqlTables, cli_webjar_dir, config.inComposition, config.sharing, null, configs);
        } catch (IllegalArgumentException e) {
            e.printStackTrace();

            throw new RuntimeException("ConfigProcessor.doGenerateServerForEntry() exception: " , e);

        }
    }

    public void doGenerateServerForEntry(CompositeTemplateCompilerConfig compositeTemplateCompilerConfig, SimpleTemplateCompilerConfig config, TemplatesProjectConfiguration configs, Locations locations, String cli_src_dir, String l2p_src_dir, String cli_webjar_dir) {
        TemplateBindingsSchema bindingsSchema=compilerUtil.getBindingsSchema(config);

        Document doc;
        try {
            doc = readTemplateFromLibraryPath(config,locations.getTemplateLibraryPath(), locations);
            generate(doc, locations, config.name, config.fullyQualifiedName, config.package_, cli_src_dir, l2p_src_dir, "resource", configs.jsonschema, configs.documentation, bindingsSchema, configs.sqlTables, cli_webjar_dir, config.inComposition, compositeTemplateCompilerConfig.sharing, compositeTemplateCompilerConfig.consistsOf, configs);
        } catch (SecurityException
                 | IllegalArgumentException e) {
            e.printStackTrace();

            System.out.println(Arrays.asList("doc", config.name, config.package_, cli_src_dir, l2p_src_dir, "resource", bindingsSchema));
            throw new RuntimeException("ConfigProcessor.doGenerateServerForEntry() exception: " , e);
        }
    }

    public void doGenerateServerForEntry1(Document doc, SimpleTemplateCompilerConfig config, TemplatesProjectConfiguration configs, Locations locations, String cli_src_dir, String l2p_src_dir, String cli_webjar_dir) {
        TemplateBindingsSchema bindingsSchema=compilerUtil.getBindingsSchema(config);
        try {
            generate(doc, locations, config.name, config.fullyQualifiedName, config.package_, cli_src_dir, l2p_src_dir, "resource", configs.jsonschema, configs.documentation, bindingsSchema, configs.sqlTables, cli_webjar_dir, config.inComposition, config.sharing, null, configs);
        } catch (SecurityException e) {
            e.printStackTrace();
            throw new RuntimeException("ConfigProcessor.doGenerateServerForEntry2() exception: " , e);

        }
    }

    public boolean generate(Document doc, Locations locations, String templateName, String templateFullyQualifiedName, String packageName, String cli_src_dir, String l2p_src_dir, String resource, String jsonschema, String documentation,
                            TemplateBindingsSchema bindingsSchema, Map<String, Map<String, String>> sqlTables, String cli_webjar_dir, boolean inComposition, List<String> sharing, String consistsOf, TemplatesProjectConfiguration configs) {
        try {
            String bn= compilerUtil.templateNameClass(templateName);
            String bnI= compilerUtil.templateNameClass(templateName)+"Interface";
            String bnTM= compilerUtil.templateNameClass(templateName)+"TypeManagement";
            String bnTR= compilerUtil.templateNameClass(templateName)+"TypedRecord";
            String bean=compilerUtil.commonNameClass(templateName);
            String outputs=compilerUtil.outputsNameClass(templateName);
            String inputs=compilerUtil.inputsNameClass(templateName);
            String integratorBuilder=compilerUtil.integratorBuilderNameClass(templateName);
            String compositeBeanNameClass=compilerUtil.commonNameClass(templateName);


            // ignore the composite templates when building join table.
            if (consistsOf==null) buildJoinTable(templateFullyQualifiedName, bindingsSchema);
            buildUniqueTable(templateFullyQualifiedName, bindingsSchema);


            //System.out.println("Generating for template: " + templateName + " fully qualified name: " + templateFullyQualifiedName + " package: " + packageName );
            IndexedDocument indexed = makeIndexedDocument(doc);
            u.getBundle(doc).get(0).getStatement().clear();
            u.getBundle(doc).get(0).getStatement().addAll(u.getStatement(indexed.toDocument()));


            boolean val0=true;
            boolean val1=true;
            boolean val2=true;
            boolean val2b=true;
            boolean val5=true;
            boolean val6=true;
            boolean val3=true;
            boolean val4=true;

            boolean val7=true;



            String integratorPackage = locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.OUTPUTS);
            String integratorDir = locations.convertToDirectory(integratorPackage);
            compilerProcessor.generateRecord2Record(configs, locations,  RECORD_2_RECORD+".java").save();

            if (!inComposition) {
                // generating client first to ensure successor is calculated
                Pair<SpecificationFile, Map<Integer, List<Integer>>> tmp = compilerCommon.generateCommonLib(configs, locations, doc, bn, templateName, templateFullyQualifiedName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.COMMON), bindingsSchema, indexed, BeanKind.SIMPLE, bn + DOT_JAVA_EXTENSION, consistsOf);
                SpecificationFile spec2 = tmp.getLeft();
                val2=spec2.save();
                Map<Integer, List<Integer>> successorTable = tmp.getRight();

                //ensure type declaration code is executed
                SpecificationFile spec5 = compilerTypeManagement.generateTypeDeclaration(configs, locations, doc, bn, templateName, packageName, bindingsSchema, locations.convertToDirectory(l2p_src_dir,locations.getBackendPackage(templateFullyQualifiedName)), bnTM );
                val5 = spec5.save();

                // before propagation generation
                SpecificationFile spec0 = compilerExpansionBuilder.generateBuilderSpecification(configs, locations, doc, bn, templateName, templateFullyQualifiedName, packageName, bindingsSchema, successorTable, locations.convertToDirectory(l2p_src_dir,locations.getBackendPackage(templateFullyQualifiedName)), bn );
                val0 = spec0.save();

                SpecificationFile spec1 = compilerBuilderInterface.generateBuilderInterfaceSpecification(configs, locations, bn, templateName, packageName, bindingsSchema, locations.convertToDirectory(l2p_src_dir,locations.getBackendPackage(templateFullyQualifiedName)), bnI + DOT_JAVA_EXTENSION);
                val1= spec1.save();

                SpecificationFile spec2b = compilerSQL.generateSQLInterface(configs, locations, SQL_INTERFACE);
                val2b = spec2b.save();
                val2 = val2 & val2b;

                SpecificationFile spec6 = compilerTypedRecord.generatedTypedRecordConstructor(configs, locations, doc, bn, templateName, templateFullyQualifiedName, packageName, resource, bindingsSchema, locations.convertToDirectory(l2p_src_dir,locations.getBackendPackage(templateFullyQualifiedName)), bnTR + DOT_JAVA_EXTENSION);
                val6 = spec6.save();

                SpecificationFile tableConfiguratorWithMap=compilerTableConfiguratorWithMap.generateTableConfigurator(configs, locations, locations.convertToDirectory(l2p_src_dir,locations.getConfiguratorBackendPackage(configs.name)));
                tableConfiguratorWithMap.save();

                SpecificationFile tableConfiguratorForTypes=compilerTableConfiguratorForTypes.generateTableConfigurator(configs, locations, locations.convertToDirectory(l2p_src_dir,locations.getConfiguratorBackendPackage(configs.name)));
                tableConfiguratorForTypes.save();

                SpecificationFile spec3 = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName, bindingsSchema, BeanKind.SIMPLE, BeanDirection.COMMON, null, null, null, bean + DOT_JAVA_EXTENSION);
                val3 = spec3.save();

                if (configs.integrator) {

                    SpecificationFile spec3b = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName,  bindingsSchema, BeanKind.SIMPLE, BeanDirection.OUTPUTS, null, null, null, outputs + DOT_JAVA_EXTENSION);
                    val3 = val3 & spec3b.save();

                    SpecificationFile spec3c = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName, bindingsSchema, BeanKind.SIMPLE, BeanDirection.INPUTS, null, null, null, inputs + DOT_JAVA_EXTENSION);
                    val3 = val3 & spec3c.save();

                    SpecificationFile spec7 = compilerIntegrator.generateIntegrator(configs, locations, templateName, templateFullyQualifiedName, integratorPackage, bindingsSchema, LOGGER, BeanKind.SIMPLE, consistsOf, integratorDir, integratorBuilder + DOT_JAVA_EXTENSION);
                    val3 = val3 & spec7.save();

                    SpecificationFile spec4b = compilerProcessor.generateProcessor(configs,locations, templateName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.INPUTS), bindingsSchema, IN_INTEGRATOR, BeanDirection.INPUTS, compilerUtil.processorNameClass(templateName,BeanDirection.INPUTS) + DOT_JAVA_EXTENSION, consistsOf);
                    val4 = val4 & spec4b.save();

                    SpecificationFile spec4c = compilerProcessor.generateProcessor(configs,locations, templateName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.OUTPUTS), bindingsSchema, IN_INTEGRATOR, BeanDirection.OUTPUTS, compilerUtil.processorNameClass(templateName,BeanDirection.OUTPUTS) + DOT_JAVA_EXTENSION, consistsOf);
                    val4 = val4 & spec4c.save();
                }

                SpecificationFile spec4 = compilerProcessor.generateProcessor(configs, locations, templateName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.COMMON), bindingsSchema, !IN_INTEGRATOR, BeanDirection.COMMON, compilerUtil.processorNameClass(templateName) + DOT_JAVA_EXTENSION, consistsOf);
                val4 = spec4.save();


                compilerJsonSchema.generateJSonSchema(templateName, templateFullyQualifiedName, bindingsSchema, null, "#/definitions/", sharing);

                if (configs.sqlFile!=null) {
                    compilerSQL.generateSQL(templateName, bindingsSchema);
                    compilerSQL.generateSQLInsertFunction(jsonschema + SQL_INTERFACE, templateName, templateFullyQualifiedName, locations, null, cli_src_dir + "/../sql", bindingsSchema, Arrays.asList(), getInputOutputMaps(), configs.search);
                    compilerSQL.generateSQLPrimitiveTables(sqlTables,bindingsSchema);
                }
            }

            if (inComposition) {

                if (consistsOf==null) {
                    throw new NullPointerException("No composed class has been specified for composite " + templateName);
                }


                // generate the composite bean schema
                compilerJsonSchema.generateJSonSchema(templateName+"_1", templateFullyQualifiedName+"_1", bindingsSchema, null, "#/definitions/", null);


                if (configs.sqlFile!=null) compilerSQL.generateSQLInsertFunction(jsonschema + SQL_INTERFACE, templateName, templateFullyQualifiedName, locations, consistsOf, cli_src_dir + "/../sql", bindingsSchema, sharing, getInputOutputMaps(), configs.search);
                if (catalogueDescriptor!=null) catalogueDescriptor.composite(templateName, templateFullyQualifiedName, catalogueDescriptor.outputsClass(configs, locations, templateName, templateFullyQualifiedName), consistsOf, sharing, templateName + LINKER_SUFFIX);   // RS3

                SimpleTemplateCompilerConfig config = new SimpleTemplateCompilerConfig();
                config.name = compositeBeanNameClass;
                config.package_ = packageName;

                config.cbindings = OPENPROVENANCE_COMPOSITE_BEAN_JSON; //"openprovenance:composite-bean.json";
                config.template = "openprovenance:composite-bean.provn";
                TemplateBindingsSchema bindingsSchema2 = compilerUtil.getBindingsSchema(config);


                compilerJsonSchema.generateJSonSchema(templateName, templateFullyQualifiedName, bindingsSchema2, consistsOf, "#/definitions/", sharing);

                if (configs.sqlFile!=null) compilerSQL.generateSQL(templateName, bindingsSchema2);


                // LUC: FIXME: not generating processor fully, with composite subbean
                SpecificationFile spec4 = compilerProcessor.generateProcessor(configs, locations, templateName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.COMMON), bindingsSchema2, !IN_INTEGRATOR, BeanDirection.COMMON, compilerUtil.processorNameClass(templateName)  + DOT_JAVA_EXTENSION, consistsOf);
                val4 = spec4.save();

                SpecificationFile spec7b = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName, bindingsSchema2, BeanKind.COMPOSITE, BeanDirection.COMMON, consistsOf, null, null, compositeBeanNameClass + DOT_JAVA_EXTENSION);
                if (spec7b!=null) {
                    val3 = val3 & spec7b.save();
                }

                if (configs.integrator) {
                    SpecificationFile spec7c = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName, bindingsSchema2, BeanKind.COMPOSITE, BeanDirection.OUTPUTS, consistsOf, null, null, outputs + DOT_JAVA_EXTENSION);
                    if (spec7c != null) {
                        val3 = val3 & spec7c.save();
                    }
                    SpecificationFile spec7d = compilerBeanGenerator.generateBean(configs, locations, templateName, templateFullyQualifiedName, bindingsSchema2, BeanKind.COMPOSITE, BeanDirection.INPUTS, consistsOf, sharing, null, inputs + DOT_JAVA_EXTENSION);
                    if (spec7d != null) {
                        val3 = val3 & spec7d.save();
                    }
                }

                Pair<SpecificationFile, Map<Integer, List<Integer>>> tmp = compilerCommon.generateCommonLib(configs, locations, doc, bn, templateName, templateFullyQualifiedName, locations.getBeansPackage(templateFullyQualifiedName, BeanDirection.COMMON), bindingsSchema2, indexed, BeanKind.COMPOSITE, bn + DOT_JAVA_EXTENSION,consistsOf);
                if (tmp.getLeft()!=null) {
                    SpecificationFile spec2 = tmp.getLeft();
                    val3 = val3 & spec2.save();
                }


                if (configs.integrator) {
                    SpecificationFile spec7 = compilerIntegrator.generateIntegrator(configs, locations, templateName, templateFullyQualifiedName, integratorPackage, bindingsSchema2, LOGGER, BeanKind.COMPOSITE, consistsOf, integratorDir, integratorBuilder + DOT_JAVA_EXTENSION);
                    val3 = val3 & spec7.save();
                }

            }

            if (!inComposition) {
                final String cli_webjar_html_dir = cli_webjar_dir + "/html";
                new File(cli_webjar_html_dir).mkdirs();
                compilerDocumentation.generateDocumentation(documentation, templateName, templateFullyQualifiedName, cli_webjar_html_dir, bindingsSchema, null,
                        CompilerSubtype.subtypes(configs).stream().filter(st -> Objects.equals(st.refines, templateFullyQualifiedName)).collect(Collectors.toList()));
            } else {
                final String cli_webjar_html_dir = cli_webjar_dir + "/html";
                new File(cli_webjar_html_dir).mkdirs();
                compilerDocumentation.generateDocumentation(documentation, templateName, templateFullyQualifiedName, cli_webjar_html_dir, bindingsSchema, sharing);
            }


            return val1 & val2 & val3 & val4;

        } catch (Exception e) {
            e.printStackTrace();
            return false;

        }
    }

    private final Map<String, Map<String,String>> inputMap =new HashMap<>();
    private final Map<String, Map<String,String>> outputMap=new HashMap<>();
    private HashMap<String, Map<String, Map<String, String>>> ioMap=null;


    public Map<String,Map<String, Map<String, String>>> getInputOutputMaps() {
        if (ioMap!=null) return ioMap;
        HashMap<String, Map<String, Map<String, String>>> map = new HashMap<>() {{
            put(INPUT, inputMap);
            put(OUTPUT, outputMap);
        }};
        this.ioMap=map;
        return map;
    }

    public Map<String, Set<String>> getUniqueMap() {
        return uniqueMap;
    }

    public void buildJoinTable(String templateName, TemplateBindingsSchema bindingsSchema) {
            for (String key: descriptorUtils.fieldNames(bindingsSchema)) {
                Optional<String> sqlRelationName=descriptorUtils.getSqlTable(key, bindingsSchema);
                if (descriptorUtils.isOutput(key, bindingsSchema)) {
                    sqlRelationName.ifPresent(rel -> {
                        Map<String, String> map = outputMap.computeIfAbsent(templateName, any -> new HashMap<>());
                        map.put(key, rel);
                    });
                } else if (descriptorUtils.isInput(key, bindingsSchema)) {
                    sqlRelationName.ifPresent(rel -> {
                        Map<String, String> map = inputMap.computeIfAbsent(templateName, any -> new HashMap<>());
                        map.put(key, rel);
                    });

                }


        }
    }
    
    private Map<String,Set<String>> uniqueMap=new HashMap<>();

    public void buildUniqueTable(String templateName, TemplateBindingsSchema bindingsSchema) {
        for (String key : descriptorUtils.fieldNames(bindingsSchema)) {
            Optional<Boolean> optUnique = descriptorUtils.isUnique(key, bindingsSchema);
            if (optUnique.isPresent() && optUnique.get()) {
                Set<String> set = uniqueMap.computeIfAbsent(templateName, any -> new HashSet<>());
                set.add(key);
            }
        }
    }

    private IndexedDocument makeIndexedDocument(Document doc) {
        IndexedDocument indexed=new IndexedDocument(pFactory, pFactory.newDocument(),true);
        Bundle bun=u.getBundle(doc).get(0);
        u.forAllStatement(bun.getStatement(), indexed);

        indexed.getWasDerivedFrom().forEach(wdf -> {
            if (wdf.getId() == null) {
                wdf.setId(gensym());
            }
        });
        return indexed;
    }

    public CompilerJsonSchema getCompilerJsonSchema() {
        return compilerJsonSchema;
    }

    public static void main(String [] args) {
        //System.out.println(Arrays.asList(args));

        if (args.length!=5) {
            // display args
            throw new IllegalArgumentException("Usage: ConfigProcessor <config-file> <inputBaseDir>  <cbindingsBaseDir>  <outputBaseDir> <templatePath> ");
        }
        org.openprovenance.prov.vanilla.ProvFactory pf=new org.openprovenance.prov.vanilla.ProvFactory();
        ConfigProcessor cp=new ConfigProcessor(pf);
        String inputBaseDir=args[1];
        String cbindingsBaseDir=args[2];
        String outputBaseDir=args[3];
        List<String> templatePath=Arrays.asList(args[4].split(":"));

        cp.processTemplateGenerationConfig(args[0],inputBaseDir, cbindingsBaseDir, outputBaseDir, templatePath, pf);
    }


    /**
     * T60: writes the class that escapes the texts of a record in CSV, which the generated builders call, next to them: a client needs no other library for it.
     * T87: in the package of the builders, not in org.openprovenance.prov.client: JSweet makes an object org for a class there, which hides the org of the
     * candy, and with it org.openprovenance.prov.utils.Pseudonyms.
     */
    static void writeCsvText(String directory, String aPackage, String extension) {
        String file = CSV_TEXT + "." + extension;
        try (java.io.InputStream in = ConfigProcessor.class.getResourceAsStream("/client/" + file)) {
            java.nio.file.Path dir = java.nio.file.Files.createDirectories(java.nio.file.Path.of(directory));
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.writeString(dir.resolve(file), text.replace("${PACKAGE}", aPackage));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
