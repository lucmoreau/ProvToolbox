package org.openprovenance.prov.template.compiler;

import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.common.BeanDirection;
import org.openprovenance.prov.template.compiler.configuration.*;
import org.openprovenance.prov.template.compiler.past.Constructor;
import org.openprovenance.prov.template.compiler.past.Method;
import org.openprovenance.prov.template.compiler.past.PastFactory;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.descriptors.TemplateBindingsSchema;

import javax.lang.model.element.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJava;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.emptyGenerator;
import static org.openprovenance.prov.template.compiler.ConfigProcessor.*;
import static org.openprovenance.prov.template.compiler.past.Assignment.ASSIGNMENT;
import static org.openprovenance.prov.template.compiler.past.Constant.CONSTANT;
import static org.openprovenance.prov.template.compiler.past.Constructor.CONSTRUCTOR;
import static org.openprovenance.prov.template.compiler.past.Field.FIELD;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.CONSTRUCTOR_CALL;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.Return.RETURN;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.*;

public class CompilerQueryInvokerWithPrincipal {

    /**
     * Thread-scoped idempotency-key carrier (see {@code SubmissionKeyManager}):
     * the generated composer appends {@code SubmissionKeyManager.asSqlLiteral()}
     * — {@code NULL} when the request carried no {@code Idempotency-Key} header —
     * as the {@code submission_key} value of the {@code record_index} insert.
     * One key per submission: the simple path stamps its single row, the
     * composite path stamps only the parent row (the {@code distinct(parent)}
     * insert), never the per-element rows.
     */
    private static final ClassName SUBMISSION_KEY_MANAGER =
            get("SubmissionKeyManager", "org.openprovenance.prov.model.interop");

    private final CompilerUtil compilerUtil;
    private final CompilerQueryInvoker delegateCompiler;
    private final PastFactory pastFactory;
    private final ProvFactory pFactory;


    public CompilerQueryInvokerWithPrincipal(ProvFactory pFactory, CompilerQueryInvoker delegateCompiler) {
        this.pFactory = pFactory;
        this.compilerUtil=new CompilerUtil(pFactory);
        this.delegateCompiler=delegateCompiler;
        this.pastFactory = compilerUtil.getPastFactory();

    }

    public SpecificationFile generateQueryInvokerWithPrincipal(TemplatesProjectConfiguration configs, Locations locations, String fileName) {
        StackTraceElement stackTraceElement=compilerUtil.thisMethodAndLine();

        org.openprovenance.prov.template.compiler.past.Class pastClass = pastFactory.CLASS(QUERY_INVOKER2WP)
                .MODIFIERS(Modifier.PUBLIC)
                .INTERFACES(ClassName.get(INPUT_PROCESSOR, locations.getFilePackage(configs.name, INPUT_PROCESSOR)));

        ClassName QUERY_INVOKER2_CLASS = get(QUERY_INVOKER2, locations.getFilePackage(configs.name, QUERY_INVOKER2));
        pastClass.FIELDS(
                FIELD(SB_VAR, STRING_BUILDER).MODIFIERS(Modifier.FINAL),
                FIELD(LINKING_VAR, _bool).MODIFIERS(Modifier.FINAL),
                FIELD(PRINCIPAL_VAR, STRING).MODIFIERS(Modifier.FINAL),
                FIELD(QUERY_INVOKER_VAR, QUERY_INVOKER2_CLASS).MODIFIERS(Modifier.FINAL)
        );

        Constructor c1 = CONSTRUCTOR()
                .MODIFIERS(Modifier.PUBLIC)
                .PARAMETER(STRING_BUILDER, SB_VAR)
                .PARAMETER(STRING, PRINCIPAL_VAR)
                .PARAMETER(QUERY_INVOKER2_CLASS, QUERY_INVOKER_VAR)
                .commentFileLocation()
                .BODY(
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), SB_VAR), VARIABLE(SB_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), LINKING_VAR), CONSTANT(false)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), PRINCIPAL_VAR), VARIABLE(PRINCIPAL_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), QUERY_INVOKER_VAR), VARIABLE(QUERY_INVOKER_VAR))
                );
        pastClass.CONSTRUCTOR(c1);

        Constructor c2 = CONSTRUCTOR()
                .MODIFIERS(Modifier.PUBLIC)
                .PARAMETER(STRING_BUILDER, SB_VAR)
                .PARAMETER(STRING, PRINCIPAL_VAR)
                .commentFileLocation()
                .BODY(
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), SB_VAR), VARIABLE(SB_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), LINKING_VAR), CONSTANT(false)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), PRINCIPAL_VAR), VARIABLE(PRINCIPAL_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), QUERY_INVOKER_VAR),
                                CONSTRUCTOR_CALL(QUERY_INVOKER2_CLASS, List.of(VARIABLE(SB_VAR), VARIABLE(LINKING_VAR))))
                );
        pastClass.CONSTRUCTOR(c2);

        Constructor c3 = CONSTRUCTOR()
                .MODIFIERS(Modifier.PUBLIC)
                .PARAMETER(STRING_BUILDER, SB_VAR)
                .PARAMETER(_bool, LINKING_VAR)
                .PARAMETER(STRING, PRINCIPAL_VAR)
                .commentFileLocation()
                .BODY(
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), SB_VAR), VARIABLE(SB_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), LINKING_VAR), VARIABLE(LINKING_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), PRINCIPAL_VAR), VARIABLE(PRINCIPAL_VAR)),
                        ASSIGNMENT( METHOD_CALL(VARIABLE("this"), QUERY_INVOKER_VAR),
                                CONSTRUCTOR_CALL(QUERY_INVOKER2_CLASS, List.of(VARIABLE(SB_VAR), VARIABLE(LINKING_VAR))))
                );
        pastClass.CONSTRUCTOR(c3);


        Set<String> foundSpecialTypes=new HashSet<>();

        for (TemplateCompilerConfig config : configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(config)) continue; // T36 (R11): a subtype adds nothing to the server side
            final String inputsNameClass = compilerUtil.inputsNameClass(config.name);
            final ClassName inputClassName = get(inputsNameClass,locations.getBeansPackage(config.fullyQualifiedName, BeanDirection.INPUTS));

            Method m = METHOD(PROCESS_METHOD_NAME)
                    .commentFileLocation()
                    .MODIFIERS(Modifier.PUBLIC, Modifier.FINAL)
                    .PARAMETER(inputClassName, BEAN_VAR)
                    .RETURNS(inputClassName)
                    ;

            if (config instanceof SimpleTemplateCompilerConfig) {
                simpleQueryInvoker(configs, config, foundSpecialTypes, m);
            } else {
                compositeQueryInvoker(configs, locations, config, foundSpecialTypes, SB_VAR, m, BEAN_VAR, false);
            }
            m.BODY(RETURN(VARIABLE(BEAN_VAR)));
            pastClass.METHOD(m);
        }

        String myPackage = locations.getFilePackage(configs.name, fileName);
        // T50: no Python: QueryInvoker4 needs prov-model's SubmissionKeyManager, and access control is on the (Java) server side
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, myPackage, configs, locations.convertToBackendDirectory(myPackage), stackTraceElement, compilerUtil);
        return new SpecificationFile(javaGenerator, emptyGenerator);

    }

    private void simpleQueryInvoker(TemplatesProjectConfiguration configs, TemplateCompilerConfig config, Set<String> foundSpecialTypes, Method method) {
        method.commentFileLocation();
        TemplateBindingsSchema bindingsSchema=compilerUtil.getBindingsSchema((SimpleTemplateCompilerConfig) config);

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "WITH \n    insertion_result AS (  ")))
        );

        delegateCompiler.simpleQueryInvoker(configs, config, foundSpecialTypes, method, BEAN_VAR, QUERY_INVOKER_VAR);

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(")")))
        );

        insertAccessControlSimple(config, method, bindingsSchema);

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( ";\n")))
        );


    }

    private void insertAccessControlSimple(TemplateCompilerConfig config, Method method, TemplateBindingsSchema bindingsSchema) {

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("\nINSERT INTO record_index(key,table_name,principal,submission_key)\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "VALUES ((SELECT id FROM insertion_result),\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(CONSTANT(config.name))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(",\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(VARIABLE(PRINCIPAL_VAR))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(",\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(SUBMISSION_KEY_MANAGER, "asSqlLiteral", List.of()))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(")\nRETURNING (SELECT ID FROM insertion_result) as id\n")))

                );

        for (String key: descriptorUtils.fieldNames(bindingsSchema)) {
            if (descriptorUtils.isOutput(key, bindingsSchema)) {
                method.BODY(
                        METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(","))),
                        METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("(SELECT " + key + " FROM insertion_result)")))
                );
            }
        }
    }

    private void insertAccessControlComposite(TemplateCompilerConfig config, String sbVar, Method method, SimpleTemplateCompilerConfig composee, TemplateBindingsSchema bindingsSchema) {

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(  "insertion_result2 AS ("))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "\n   INSERT INTO record_index(key,table_name,principal)\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "   SELECT id,"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(CONSTANT(composee.name))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( ","))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(VARIABLE(PRINCIPAL_VAR))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "\n   FROM insertion_result\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "   returning *),\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("insertion_result3 AS ("))),

                // The parent row alone carries the submission key: one key per
                // POST, and this is the row whose (key, table_name) addresses the
                // composite record for duplicate-recovery. Element rows above
                // (insertion_result2) stay keyless.
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("\n   INSERT INTO record_index(key,table_name,principal,submission_key)\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("   SELECT distinct(parent) as key,"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(CONSTANT(config.name))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(","))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(VARIABLE(QUERY_INVOKER_VAR), CONVERT_TO_NON_NULLABLE_TEXT, List.of(VARIABLE(PRINCIPAL_VAR))))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(","))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(METHOD_CALL(SUBMISSION_KEY_MANAGER, "asSqlLiteral", List.of()))),
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("\n   from insertion_result)\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT("select * from insertion_result\n")))

                );
    }


    public void compositeQueryInvoker(TemplatesProjectConfiguration configs, Locations locations, TemplateCompilerConfig config, Set<String> foundSpecialTypes, final String sbVar, Method method, String variableBean, boolean withBean) {
        CompositeTemplateCompilerConfig compositeConfig=(CompositeTemplateCompilerConfig ) config;

        method.commentFileLocation();

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT(  "---- query invoker for  " + compositeConfig.name + " (with Principal)\n\n"))),

                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( "WITH \n    insertion_result AS (  ")))
        );

        delegateCompiler.compositeQueryInvoker(configs,locations, config, foundSpecialTypes, method, variableBean, false, QUERY_INVOKER_VAR);

        method.BODY( METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( " ), "))) );

        SimpleTemplateCompilerConfig composee = null;
        for (TemplateCompilerConfig c: configs.templates) {
            if (TemplateConfigurationEnum.isClientSide(c)) continue; // T36 (R11): a subtype adds nothing to the server side
            if (compositeConfig.consistsOf.equals(c.fullyQualifiedName)) {
                composee=(SimpleTemplateCompilerConfig) c;
            }
        }
        if (composee==null) throw new IllegalStateException("No composee found " + compositeConfig.consistsOf + " for composite " + compositeConfig.fullyQualifiedName);

        insertAccessControlComposite(config, sbVar, method, composee, compilerUtil.getBindingsSchema(composee));

        method.BODY(
                METHOD_CALL(VARIABLE(SB_VAR), "append", List.of(CONSTANT( ";\n")))
        );

    }

}