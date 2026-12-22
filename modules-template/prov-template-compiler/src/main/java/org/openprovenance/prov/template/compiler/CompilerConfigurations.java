package org.openprovenance.prov.template.compiler;


import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.common.BeanDirection;
import org.openprovenance.prov.template.compiler.configuration.*;
import org.openprovenance.prov.template.compiler.past.*;
import org.openprovenance.prov.template.compiler.past.Class;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.compiler.past.type.ParameterizedType;
import org.openprovenance.prov.template.compiler.past.type.TypeName;
import org.openprovenance.prov.template.compiler.past.type.TypeVariable;


import javax.lang.model.element.Modifier;

import java.util.List;
import java.util.function.Supplier;


import static org.openprovenance.prov.template.compiler.common.Constants.*;
import static org.openprovenance.prov.template.compiler.common.Constants.BUILDER_INTERFACE;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJava;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generatePython;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJavaScript;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.emptyGenerator;
import static org.openprovenance.prov.template.compiler.past.Assignment.ASSIGNMENT;
import static org.openprovenance.prov.template.compiler.past.CastExpression.CAST;
import static org.openprovenance.prov.template.compiler.past.Constructor.CONSTRUCTOR;
import static org.openprovenance.prov.template.compiler.past.Definition.DEFINITION;
import static org.openprovenance.prov.template.compiler.past.Field.FIELD;
import static org.openprovenance.prov.template.compiler.past.LambdaExpression.LAMBDA;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.FUNCTIONAL_METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.Parameter.PARAMETER;
import static org.openprovenance.prov.template.compiler.past.Return.RETURN;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;
import static org.openprovenance.prov.template.compiler.past.Variable.VariableKind.FIELD_VARIABLE;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.*;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.FUNCTION_OBJARRAY_TO_TYPE;
import static org.openprovenance.prov.template.compiler.past.type.TypeVariable.T;

public class CompilerConfigurations {
    public static final String RECORD_2_RECORD = "Record2Record";
    public static final String PROCESS = "process";
    private final CompilerUtil compilerUtil;

    public CompilerConfigurations(ProvFactory pFactory) {
        this.compilerUtil=new CompilerUtil(pFactory);
    }

    static final String CONVERTER_VAR="converter";


    static final String ENACTOR_VAR = "beanEnactor";

    private SpecificationFile generateConfigurator(TemplatesProjectConfiguration configs,
                                                  Locations locations,
                                                  String theConfiguratorName,
                                                  TypeName typeName,
                                                  SixtetConsumer<String, String, Method, ClassName, TypeName, TypeName> generator,
                                                  String generatorMethod,
                                                  BeanDirection direction,
                                                  TypeName constructParameterType,
                                                  String constructorParameter,
                                                  TypeVariable parametericType,
                                                  boolean defaultBehaviour,
                                                  String beanPackage,
                                                  BeanDirection outDirection,
                                                  String directory,
                                                  String fileName) {
        StackTraceElement stackTraceElement=compilerUtil.thisMethodAndLine();

        final ParameterizedType tableConfiguratorType = ParameterizedType.get(org.openprovenance.prov.template.compiler.past.type.ClassName.get(TABLE_CONFIGURATOR,locations.getFilePackage(configs.name, TABLE_CONFIGURATOR)), typeName);

        PastFactory pastFactory=new PastFactory();
        Class pastClass = pastFactory.CLASS(theConfiguratorName)
                .MODIFIERS(Modifier.PUBLIC)
                .COMMENT("The table configurator $N\n", theConfiguratorName);



        // the following in only used for the enactorConfigurator
        if (constructParameterType!=null && constructorParameter!=null) {
            pastClass.FIELDS(FIELD(constructorParameter, constructParameterType).MODIFIERS(Modifier.FINAL, Modifier.PRIVATE));
            Constructor cspec= CONSTRUCTOR() // constructor
                    .MODIFIERS(Modifier.PUBLIC)
                    .PARAMETER(constructParameterType,constructorParameter);
            compilerUtil.debugFileLocation(cspec);

            cspec.BODY(ASSIGNMENT( METHOD_CALL(VARIABLE("this"), constructorParameter),VARIABLE(constructorParameter)));
            pastClass.CONSTRUCTOR(cspec);
        }


        if (parametericType!=null)  pastClass.TYPE_VARIABLES(parametericType);
        pastClass.INTERFACES(tableConfiguratorType);


        for (TemplateCompilerConfig config : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(config)) continue; // T36 (R11): a subtype adds nothing to the server side
            final String templateNameClass = compilerUtil.templateNameClass(config.name);

            final String inBeanNameClass = compilerUtil.beanNameClass(config.name, direction);
            final String outBeanNameClass = compilerUtil.beanNameClass(config.name, outDirection);
            final org.openprovenance.prov.template.compiler.past.type.ClassName className = get(templateNameClass,locations.getBeansPackage(config.fullyQualifiedName, BeanDirection.COMMON));
            String builderParameter = "builder";

            Method method = METHOD(config.name)
                    .COMMENT("Gets configuration\n")
                    .COMMENT("@param $N builder for template $N\n", builderParameter, config.name)
                    .COMMENT("@return $T\n", STRING_ARRAY)
                    .MODIFIERS(Modifier.PUBLIC, Modifier.FINAL)
                    .PARAMETER(className, builderParameter)
                    .RETURNS(typeName);
            compilerUtil.debugFileLocation(method);

            if (config instanceof SimpleTemplateCompilerConfig || defaultBehaviour) {

                generator.accept(builderParameter,
                        config.fullyQualifiedName,
                        method,
                        className,
                        get(inBeanNameClass,(direction==BeanDirection.COMMON)? locations.getBeansPackage(config.fullyQualifiedName, BeanDirection.COMMON) : locations.getBeansPackage(config.fullyQualifiedName, direction)),
                        get(outBeanNameClass,(direction==BeanDirection.COMMON)? locations.getBeansPackage(config.fullyQualifiedName, BeanDirection.COMMON) : locations.getBeansPackage(config.fullyQualifiedName, direction))
                );
            } else {
                method.BODY(RETURN(Constant.getNull()));
            }
            pastClass.METHOD(method);

        }


        String thePackage=locations.getFilePackage(configs.name, theConfiguratorName);
        Supplier<Boolean> pythonGenerator=() -> generatePython(pastClass, thePackage, locations, stackTraceElement);
        // T53: the Logger's tables (simpleBeanConverters, ...) are made by configurators, in JavaScript too
        Supplier<Boolean> jsGenerator = () -> generateJavaScript(pastClass, thePackage, locations, stackTraceElement);
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, thePackage, configs, directory, stackTraceElement, compilerUtil);
        return new SpecificationFile(javaGenerator, pythonGenerator, jsGenerator, emptyGenerator);
    }

    public SpecificationFile generateRelation0Configurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, MAP_STRING_MAP_STRING_INTARRAY, this::generateRelation0, "generateRelation0Configurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateRelationConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, T(), this::generateRelation, "generateRelationConfigurator", BeanDirection.COMMON, BIFUNCTION_MAP_STRING_MAP_STRING_INTARRAY_STRINGARRAY_TO_T, CONVERTER_VAR, T(), false, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateBuilderProcessorConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, T(), this::generateBuilderProcessor, "generateBuilderProcessorConfigurator", BeanDirection.COMMON, FUNCTION_BUILDER_T, PROCESSOR, T(), false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateObjectRecordMakerConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_OBJ_ARRAY, new WrapperClass(locations)::generateObjectRecordMaker, "generateObjectRecordMakerConfigurator", BeanDirection.COMMON, MAP_STRING_FILEBUILDER, DISPATCHER_VAR, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateSqlConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_STRING, this::generateMethodRecord2SqlConverter, "generateSqlConfigurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateSemanticTypeConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, STRING, this::generateSemanticType, "generateSemanticType", BeanDirection.COMMON, null, null, null, true, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generatePropertyOrderConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, STRING_ARRAY, this::generatePropertyOrder, "generatePropertyOrder", BeanDirection.COMMON, null, null, null, true, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateInputsConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, STRING_ARRAY, this::generateInputPropertyOrder, "generateInputsConfigurator", BeanDirection.COMMON, null, null, null, true, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateOutputsConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, STRING_ARRAY, this::generateOutputPropertyOrder, "generateOutputPropertyOrder", BeanDirection.COMMON, null, null, null, true, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateCsvConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_STRING, this::generateMethodRecord2CsvConverter, "generateCsvConfigurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateCsvConfigurator2(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_BEAN_TO_STRING, this::generateMethodRecord2CsvConverter2, "generateCsvConfigurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateCsvConfiguratorOutput(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_BEAN_TO_STRING, this::generateMethodRecord2CsvConverterOutputs, "generateCsvConfigurator", BeanDirection.OUTPUTS, null, null, null, false, null, BeanDirection.OUTPUTS, directory, fileName);
    }


    public SpecificationFile generateBuilderConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName,  get(BUILDER_INTERFACE,CLIENT_PACKAGE), this::generateReturnSelf, "generateReturnSelf", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateSqlInsertConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, STRING, this::generateSqlInsert, "generateSqlInsert", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateConverterConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_ANY, this::generateMethodRecordConverter, "generateConverterConfigurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateRecord2RecordConfiguration(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
       // internal interfacee generated separately
        // was org.openprovenance.prov.template.compiler.past.type.ClassName record2recordType=get(RECORD_2_RECORD_CONFIGURATOR+"."+RECORD_2_RECORD, locations.getFilePackage(configs.name, RECORD_2_RECORD_CONFIGURATOR));
        org.openprovenance.prov.template.compiler.past.type.ClassName record2recordType=get(RECORD_2_RECORD, locations.getFilePackage(configs.name, RECORD_2_RECORD_CONFIGURATOR));
        return  generateConfigurator(configs, locations, theConfiguratorName, record2recordType, this::generateMethodRecord2RecordConverter, "generateConverterConfigurator", BeanDirection.COMMON, null, null, null, false, null, BeanDirection.COMMON, directory, fileName);
    }
    public SpecificationFile generateEnactorConfigurator(TemplatesProjectConfiguration configs, String theConfiguratorName, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_ANY, this::generateMethodEnactor, "generateEnactorConfigurator", BeanDirection.COMMON, get(BEAN_PROCESSOR,locations.getFilePackage(configs.name, BEAN_PROCESSOR)), ENACTOR_VAR, null, false, null, BeanDirection.COMMON, directory, fileName);
    }

    public SpecificationFile generateEnactorConfigurator2(TemplatesProjectConfiguration configs, String theConfiguratorName, String integrator_package, Locations locations, String directory, String fileName) {
        return  generateConfigurator(configs, locations, theConfiguratorName, FUNCTION_OBJARRAY_TO_ANY, new WrapperClass2(locations,this)::generateMethodEnactor2, "generateEnactorConfigurator2", BeanDirection.INPUTS, get(INPUT_OUTPUT_PROCESSOR,locations.getFilePackage(configs.name, INPUT_OUTPUT_PROCESSOR)), ENACTOR_VAR, null, false, integrator_package,BeanDirection.OUTPUTS, directory, fileName);
    }

    public void generateMethodRecord2SqlConverter(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(METHOD_CALL(VARIABLE(builderParameter),"aRecord2SqlConverter"))); //"return $N.aRecord2SqlConverter", builderParameter);
    }

    public void generateMethodRecord2CsvConverter(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(METHOD_CALL(VARIABLE(builderParameter), "processorConverter", List.of(METHOD_CALL(VARIABLE(builderParameter), "aArgs2CsVConverter")))));
    }


    public void generateMethodRecord2CsvConverter2(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(LAMBDA(PARAMETER("o", OBJECT))
                .returns(STRING)
                .BODY(RETURN(METHOD_CALL(CAST(beanType,VARIABLE("o")), PROCESS_METHOD_NAME, List.of(METHOD_CALL(VARIABLE(builderParameter), "aArgs2CsVConverter")))))));
    }


    public void generateMethodRecord2CsvConverterOutputs(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(LAMBDA(PARAMETER("o", OBJECT))
                .returns(STRING)
                .BODY(RETURN(METHOD_CALL(CAST(_out,VARIABLE("o")),
                        PROCESS_METHOD_NAME,
                        List.of(METHOD_CALL(METHOD_CALL(VARIABLE(builderParameter), "getIntegrator", List.of()),
                                PROCESSOR_OUTPUT_CONVERTER,
                                List.of(METHOD_CALL(VARIABLE(builderParameter), A_RECORD_CSV_CONVERTER)))))))));
    }



    public void generatePropertyOrder(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.addStatement(RETURN(METHOD_CALL(VARIABLE(builderParameter), "getPropertyOrder", List.of()))); //"return $N.getPropertyOrder()", builderParameter);
    }

    public void generateSemanticType(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.addStatement(RETURN(METHOD_CALL(VARIABLE(builderParameter), GET_SEMANTIC_TYPE, List.of()))); //"return $N.getPropertyOrder()", builderParameter);
    }




    public void generateRelation0(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY((RETURN(METHOD_CALL(className,"__relations"))));
    }

    public void generateRelation(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.addStatement(RETURN(FUNCTIONAL_METHOD_CALL(VARIABLE(CONVERTER_VAR, FIELD_VARIABLE), "apply", List.of(METHOD_CALL(className,"__relations"), METHOD_CALL(VARIABLE(builderParameter), "getPropertyOrder", List.of())))));
    }

    public void generateBuilderProcessor(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(FUNCTIONAL_METHOD_CALL(VARIABLE(PROCESSOR, FIELD_VARIABLE),"apply", List.of(VARIABLE(builderParameter)))));//"return $N.apply($N)", PROCESSOR, builderParameter);
    }

    static class WrapperClass {
        private final Locations locations;

        public void generateObjectRecordMaker(String builderParameter, String fullyQualifiedName, Method mspec, ClassName className, TypeName beanType, TypeName outType) {

            final String backendPackage = locations.getBackendPackage(fullyQualifiedName);

            String backendBuilder = className.simpleName;

            mspec.BODY(
                    DEFINITION(get(backendBuilder, backendPackage), VARIABLE(TEMPLATE_BUILDER_VARIABLE),
                            CAST(
                                    get(backendBuilder, backendPackage),
                                    METHOD_CALL(
                                            VARIABLE(DISPATCHER_VAR, FIELD_VARIABLE),
                                            "get",
                                            List.of(METHOD_CALL(VARIABLE(builderParameter), "getFullyQualifiedName", List.of()))
                                    ))),

                    RETURN(LAMBDA(PARAMETER("record", OBJECT_ARRAY))
                            .returns(OBJECT_ARRAY)
                            .BODY(RETURN(METHOD_CALL(
                                            VARIABLE(TEMPLATE_BUILDER_VARIABLE),
                                            "make",
                                            List.of(VARIABLE("record"), METHOD_CALL(VARIABLE(TEMPLATE_BUILDER_VARIABLE), "getTypedRecord", List.of()))
                                    )
                            )))  );
        }

        WrapperClass(Locations locations) {
            this.locations = locations;
        }
    }


    static class WrapperClass2 {
        private final Locations locations;
        private final CompilerConfigurations compilerConfigurations;

        public void generateMethodEnactor2(String builderParameter, String fullyQualifiedName, Method mspec, TypeName className, TypeName _inType, TypeName _outType) {
            String inPackage=locations.getBeansPackage(fullyQualifiedName, BeanDirection.INPUTS);
            ClassName inType=get(((ClassName)_inType).simpleName,inPackage);
            ClassName outType=get(((ClassName)_outType).simpleName,inPackage);

            compilerConfigurations.generateMethodEnactor2(builderParameter, fullyQualifiedName, mspec, className, inType, outType);
        }

        WrapperClass2(Locations locations, CompilerConfigurations compilerConfigurations) {
            this.locations = locations;
            this.compilerConfigurations = compilerConfigurations;
        }
    }


    public void generateInputPropertyOrder(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.addStatement(RETURN(METHOD_CALL(VARIABLE(builderParameter), "getInputs", List.of())));
    }
    public void generateOutputPropertyOrder(String builderParameter, String name, Method mspec,  TypeName className,  TypeName beanType,  TypeName _out) {
        mspec.addStatement(RETURN(METHOD_CALL(VARIABLE(builderParameter), "getOutputs", List.of())));
    }
    public void generateSqlInsert(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(METHOD_CALL(VARIABLE(builderParameter), "getSQLInsert", List.of())));
    }
    public void generateMethodRecordConverter(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(METHOD_CALL(VARIABLE(builderParameter), "aRecord2BeanConverter")));
    }

    public void generateMethodRecord2RecordConverter(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        // the bean is bound to a typed local variable before calling the generic
        // process() method: jsweet emits an explicit type witness (process<any>) which
        // TypeScript only accepts on a typed receiver, not on the untyped result of a
        // chained functional-interface call
        mspec.BODY(RETURN(LAMBDA(PARAMETER("x", OBJECT_ARRAY))
                .BODY(
                        DEFINITION(beanType, VARIABLE("bean"),
                                FUNCTIONAL_METHOD_CALL(METHOD_CALL(
                                                VARIABLE(builderParameter),
                                                "aRecord2BeanConverter"
                                        ),
                                        "apply",
                                        List.of(VARIABLE("x")))),
                        RETURN(
                                FUNCTIONAL_METHOD_CALL(
                                        VARIABLE("bean"),
                                        "process",
                                        List.of(
                                                METHOD_CALL(
                                                        VARIABLE(builderParameter),
                                                        "aArgs2RecordConverter",
                                                        List.of()
                                                )
                                        )
                                )
                        )
                )));
    }



    public void generateMethodEnactor(String builderParameter, String _name, Method mspec, TypeName className, TypeName beanType, TypeName _out) {
        mspec.COMMENT("Generated Automatically by ProvToolbox method $N.$N()", getClass().getName(), "generateMethodEnactor");
        mspec.BODY(

                DEFINITION(FUNCTION_OBJARRAY_TO_TYPE(beanType), VARIABLE("beanConverter"),
                        METHOD_CALL(VARIABLE(builderParameter), "aRecord2BeanConverter")),

                DEFINITION(FUNCTION_OBJARRAY_TO_TYPE(beanType), VARIABLE("enactor"),

                        LAMBDA(PARAMETER("array", OBJECT_ARRAY))
                                .returns(beanType)
                                .BODY(DEFINITION(beanType, VARIABLE("bean"),
                                                FUNCTIONAL_METHOD_CALL(VARIABLE("beanConverter"), "apply", List.of(VARIABLE("array")))),
                                        RETURN(
                                                FUNCTIONAL_METHOD_CALL(
                                                        VARIABLE(ENACTOR_VAR),
                                                        "process",
                                                        List.of(VARIABLE("bean"))
                                                )
                                        ))),
                RETURN(VARIABLE("enactor"))
        );
    }
    public void generateMethodEnactor2(String builderParameter, String _name, Method mspec, TypeName className, TypeName inputBeanType, TypeName outputBeanType) {

        mspec.COMMENT("Generated Automatically by ProvToolbox method $N.$N()", getClass().getName(), "generateMethodEnactor2");

        mspec.BODY(
                DEFINITION(FUNCTION_OBJARRAY_TO_TYPE(inputBeanType), VARIABLE("beanConverter"),
                        METHOD_CALL(METHOD_CALL(VARIABLE(builderParameter), "getIntegrator", List.of()),
                                "aRecord2InputsConverter")),

                DEFINITION(FUNCTION_OBJARRAY_TO_TYPE(outputBeanType), VARIABLE("enactor"),
                        LAMBDA(PARAMETER("array", OBJECT_ARRAY))
                                .returns(outputBeanType)
                                .BODY(DEFINITION(inputBeanType, VARIABLE("bean"),
                                                FUNCTIONAL_METHOD_CALL(VARIABLE("beanConverter"), "apply", List.of(VARIABLE("array")))),
                                        RETURN(
                                                FUNCTIONAL_METHOD_CALL(
                                                        VARIABLE(ENACTOR_VAR),
                                                        "process",
                                                        List.of(VARIABLE("bean"))
                                                )
                                        ))),
                RETURN(VARIABLE("enactor")));

    }


    public void generateReturnSelf(String builderParameter, String name, Method mspec, ClassName className, TypeName beanType, TypeName _out) {
        mspec.BODY(RETURN(VARIABLE(builderParameter)));
    }

}