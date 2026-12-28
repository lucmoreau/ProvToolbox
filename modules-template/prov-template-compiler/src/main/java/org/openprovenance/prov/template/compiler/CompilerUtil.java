package org.openprovenance.prov.template.compiler;

import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

//import com.squareup.javapoet.*;
import com.squareup.javapoet.MethodSpec;
import org.apache.commons.text.CaseUtils;
import org.openprovenance.prov.model.Attribute;
import org.openprovenance.prov.model.Bundle;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.model.ProvUtilities;
import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.model.Statement;
import org.openprovenance.prov.notation.ProvDeserialiser;
import org.openprovenance.prov.template.compiler.common.BeanDirection;
import org.openprovenance.prov.template.compiler.common.Constants;
import org.openprovenance.prov.template.compiler.configuration.SimpleTemplateCompilerConfig;
import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.past.CastExpression;
import org.openprovenance.prov.template.compiler.past.Expression;
import org.openprovenance.prov.template.compiler.past.PastFactory;
import org.openprovenance.prov.template.compiler.past.type.ClassName;
import org.openprovenance.prov.template.descriptors.*;
import tools.jackson.core.JacksonException;
import org.openprovenance.prov.template.core.InstantiateUtil;
import org.openprovenance.prov.template.utils.TemplateExtension;

//import com.google.common.base.CaseFormat;

import static org.openprovenance.prov.template.compiler.ConfigProcessor.*;
import static org.openprovenance.prov.template.compiler.ConfigProcessor.descriptorUtils;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.INTEGER;


public class CompilerUtil {



    private final ProvFactory pFactory;
    private final PastFactory pastFactory;
    boolean debugComment=true;




    public CompilerUtil(ProvFactory pFactory) {
        this.pFactory=pFactory;
        this.pastFactory=new PastFactory();
    }

    public String generateNewNameForVariable(String key) {
        return GENERATED_VAR_PREFIX + key;
    }

    public String capitalize(String str) {
        return str.substring(0, 1).toUpperCase()+str.substring(1);
    }
    public String capitalize1(String str) {
        return str.substring(0, 1).toUpperCase()+str.substring(1).toLowerCase();
    }

    public String templateNameClass(String templateName) {
        return capitalize(templateName) + "Builder";
    }


    public String beanNameClass(String templateName, BeanDirection beanDirection) {
        String name;
        switch (beanDirection) {
            case INPUTS:
                name= inputsNameClass(templateName);
                break;
            case OUTPUTS:
                name= outputsNameClass(templateName);
                break;
            case COMMON:
                name= commonNameClass(templateName);
                break;
            default:
                throw new IllegalStateException("Unexpected value: " + beanDirection);
        }
        return name;
    }
    public String beanNameClass(String templateName, BeanDirection beanDirection, String extension) {
        String name=beanNameClass(templateName, beanDirection);
        if (extension!=null) {
            name=name+extension;
        }
        return name;
    }
    public String commonNameClass(String templateName) {
        return capitalize(templateName) + "Bean";
    }
    public String outputsNameClass(String templateName) {
        return capitalize(templateName) + "Outputs";
    }
    public String inputsNameClass(String templateName) {
        return capitalize(templateName) + "Inputs";
    }
    public String inputsNameClass(String templateName,String extension) {
        if (extension!=null) {
            return inputsNameClass(templateName)+extension;
        } else {
            return inputsNameClass(templateName);
        }
    }
    public String outputsNameClass(String templateName,String extension) {
        if (extension!=null) {
            return outputsNameClass(templateName)+extension;
        } else {
            return outputsNameClass(templateName);
        }
    }
    public String processorNameClass(String templateName) {
        return capitalize(templateName) + "Processor";
    }
    public String processorNameClass(String templateName, BeanDirection direction) {
        if (direction==BeanDirection.COMMON) {
            return processorNameClass(templateName);
        } else {
            return capitalize(templateName) + capitalize1(direction.toString()) + "Processor";
        }
    }

    public String integratorBuilderNameClass(String templateName) {
        return capitalize(templateName) + "IntegratorBuilder";
    }
    public String integratorNameClass(String templateName, BeanDirection direction) {
        return capitalize(templateName) + capitalize1(direction.toString()) +  "Integrator";
    }
    public String loggerName(String template) {
        return "log" + capitalize(template);

    }
    public String sqlName(String template) {
        return "sqlTuple" ; //+ capitalize(template)

    }


    public void extractVariablesAndAttributes(Bundle bundle,
                                              Set<QualifiedName> allVars,
                                              Set<QualifiedName> allAtts,
                                              ProvFactory pFactory) {
        for (Statement statement: bundle.getStatement()) {
            Set<QualifiedName> vars= InstantiateUtil.freeVariables(statement);
            allVars.addAll(vars);
            allVars.addAll(InstantiateUtil.freeVariables(bundle));
            Set<QualifiedName> vars2= InstantiateUtil.freeAttributeVariables(statement, pFactory);
            allAtts.addAll(vars2);
        }
    }


    public String camelcase(String s) {
        //return CaseFormat.UPPER_UNDERSCORE.to(CaseFormat.UPPER_CAMEL, s);  //use guava
         return CaseUtils.toCamelCase(s,true);
    }

    final public static ProvUtilities u = new ProvUtilities();
        

    public Set<QualifiedName> allQualifiedNames(Statement statement) {
        HashSet<QualifiedName> result = new HashSet<QualifiedName>();
        for (int i = 0; i < InstantiateUtil.getFirstTimeIndex(statement); i++) {
            Object o = u.getter(statement, i);
            if (o instanceof QualifiedName) {
                QualifiedName name = (QualifiedName) o;
                result.add(name);
            } else {
                if (o instanceof List) {
                    List<QualifiedName> ll = (List<QualifiedName>) o;
                    for (QualifiedName name : ll) {
                        result.add(name);
                    }
                }
            }
        }
        return result;
    }   
    

    public HashSet<QualifiedName> allQualifiedNamesInAttributes(Statement statement, ProvFactory pf) {
        HashSet<QualifiedName> result = new HashSet<QualifiedName>();
        Collection<Attribute> ll = pf.getAttributes(statement);
        for (Attribute attr : ll) {
            result.add(attr.getElementName());
            if (attr.getType()!=null) result.add(attr.getType());
            if (attr.getValue() instanceof QualifiedName) result.add((QualifiedName)attr.getValue());
        }
        return result;
    }

    public void allQualifiedNames(Bundle bundle,
                                  Set<QualifiedName> result,
                                  ProvFactory pFactory) {
        result.add(bundle.getId());
        for (Statement statement: bundle.getStatement()) {
            Set<QualifiedName> vars=allQualifiedNames(statement);
            result.addAll(vars);
            Set<QualifiedName> vars2=allQualifiedNamesInAttributes(statement, pFactory);
            result.addAll(vars2);
        }
    }

    public Document readDocumentFromFile(String file) throws ClassNotFoundException,
            NoSuchMethodException,
            SecurityException,
            InstantiationException,
            IllegalAccessException,
            IllegalArgumentException,
            InvocationTargetException,
            FileNotFoundException {
        if (interopFrameworkAvailable()) {
            Object interop=getInteropFramework();
            Method method = interop.getClass().getMethod("readDocumentFromFile", String.class);
            Document doc=(Document)method.invoke(interop,file);
            return org.openprovenance.prov.template.core.InstantiateUtil.withCurrentTemplateNamespace(doc, pFactory);
        }
        // T44: prov-interop is not a dependency of the compiler, so it is often absent, and that is not an error:
        // the provn reader, which is a dependency, reads the templates written in provn. Any other format needs
        // prov-interop, and says so, instead of being handed to a provn parser.
        if (!file.endsWith("." + TemplateExtension.PROVN)) {
            throw new ClassNotFoundException("cannot read " + file + ": without " + INTEROP_FRAMEWORK_CLASS
                    + " on the classpath (module prov-interop) only ." + TemplateExtension.PROVN + " templates are read");
        }
        try (InputStream in = new FileInputStream(file)) {
            return org.openprovenance.prov.template.core.InstantiateUtil.withCurrentTemplateNamespace(new ProvDeserialiser(pFactory).deserialiseDocument(in), pFactory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static final String INTEROP_FRAMEWORK_CLASS = "org.openprovenance.prov.interop.InteropFramework";

    private Boolean interopFrameworkAvailable;

    /** Whether the interop framework is on the classpath; looked up once, and silently. */
    protected boolean interopFrameworkAvailable() {
        if (interopFrameworkAvailable == null) {
            try {
                Class.forName(INTEROP_FRAMEWORK_CLASS);
                interopFrameworkAvailable = true;
            } catch (ClassNotFoundException | LinkageError e) {
                interopFrameworkAvailable = false;
            }
        }
        return interopFrameworkAvailable;
    }

    public void writeDocument(String file, Document doc) throws ClassNotFoundException, NoSuchMethodException, SecurityException, InstantiationException, IllegalAccessException, IllegalArgumentException, InvocationTargetException {
        Object interop=getInteropFramework();
        Method method = interop.getClass().getMethod("writeDocument", String.class, Document.class);
        method.invoke(interop,file,doc);
    }


    public Object getInteropFramework() throws ClassNotFoundException, NoSuchMethodException, SecurityException, InstantiationException,
                                               IllegalAccessException, IllegalArgumentException, InvocationTargetException {
        Class<?> clazz = Class.forName(INTEROP_FRAMEWORK_CLASS);
        Constructor<?> ctor = clazz.getConstructor();
        return ctor.newInstance(new Object[] { }); 
    }


    public boolean saveToFile(String destinationDir, String destination, com.squareup.javapoet.JavaFile spec) {
        PrintWriter out;
        try {
            File dir=new File(destinationDir);
            if (!dir.exists() && !dir.mkdirs()) {
                System.err.println("failed to create directory " + destinationDir);
                return false;
            };
            out = new PrintWriter(destination);
            out.print(spec);
            out.close();
            return true;
        } catch (FileNotFoundException e) {
            e.printStackTrace();
            return false;
        }
    }



    public boolean saveToFile(String destinationDir, String destination, Supplier<String> spec) {
        PrintWriter out;
        try {
            File dir=new File(destinationDir);
            if (!dir.exists() && !dir.mkdirs()) {
                System.err.println("failed to create directory " + destinationDir);
                return false;
            };
            out = new PrintWriter(destination);
            out.print(spec.get());
            out.close();
            return true;
        } catch (FileNotFoundException e) {
            e.printStackTrace();
            return false;
        }
    }



    Map<String,TemplateBindingsSchema> bindingsSchemaCache=new HashMap<>();


    public TemplateBindingsSchema getBindingsSchema(SimpleTemplateCompilerConfig config) {
        if (bindingsSchemaCache.containsKey(config.cbindings)) {
            return bindingsSchemaCache.get(config.cbindings);
        } else {
            TemplateBindingsSchema bindingsSchema = getBindingsSchema(config.cbindings);
            bindingsSchemaCache.put(config.cbindings, bindingsSchema);
            return bindingsSchema;
        }
    }

    public TemplateBindingsSchema getBindingsSchema(SimpleTemplateCompilerConfig config, String baseDir) {
        if (bindingsSchemaCache.containsKey(config.cbindings)) {
            return bindingsSchemaCache.get(config.cbindings);
        } else {
            TemplateBindingsSchema bindingsSchema = getBindingsSchema(addBaseDirIfRelative(config.cbindings,baseDir));
            bindingsSchemaCache.put(config.cbindings, bindingsSchema);
            return bindingsSchema;
        }
    }



    public TemplateBindingsSchema getBindingsSchema(String bindings) {
        TemplateBindingsSchema bindingsSchema=null;
        if (bindings != null) {
            if (bindings.equals(Constants.OPENPROVENANCE_COMPOSITE_BEAN_JSON)) {
                try {
                    bindingsSchema=objectMapper.readValue(this.getClass().getResourceAsStream(RESOURCE_COMPOSITE_BEAN_JSON), TemplateBindingsSchema.class);
                } catch (JacksonException e) {
                    throw new RuntimeException(e);
                }
            } else {
                try {
                    bindingsSchema = objectMapper.readValue(new File(bindings), TemplateBindingsSchema.class);
                    // T36 (R1): the @inJson values are split out here, before the privacy policy, so no generator sees them as variables
                    org.openprovenance.prov.template.descriptors.InJsonSplitter.split(bindingsSchema, bindings);
                    // T36 part D (R12): the refusals of @performative, which are read on the ordinary values and the in-JSON values just split
                    org.openprovenance.prov.template.descriptors.PerformativeChecker.check(bindingsSchema, bindings);
                    // T31: the application's privacy policy applies wherever a bindings schema is read
                    org.openprovenance.prov.template.compiler.privacy.PrivacyPolicy privacy =
                            org.openprovenance.prov.template.compiler.privacy.PrivacyPolicy.current();
                    if (privacy != null) privacy.applyToFile(bindings, bindingsSchema);
                } catch (JacksonException e) {
                    throw new RuntimeException(e);
                }
            }
        }
        return bindingsSchema;
    }


    public org.openprovenance.prov.template.compiler.past.type.ClassName getPastDocumentTypeForDeclaredType(Map<String, List<Descriptor>> varMap, String key) {
        Class<?> cl=getJavaDocumentTypeForDeclaredType(varMap, key);
        com.squareup.javapoet.ClassName className=com.squareup.javapoet.ClassName.get(cl);
        String packge=className.packageName();
        String simpleName=className.simpleName();
        return new org.openprovenance.prov.template.compiler.past.type.ClassName(simpleName, packge);
    }

    public void generateDocumentSpecializedParameters(org.openprovenance.prov.template.compiler.past.Method method, Map<String, List<Descriptor>> theVar, Collection<String> variables) {
        for (String key: variables) {
            method.PARAMETER(getPastDocumentTypeForDeclaredType(theVar, key), key);
        }
    }


    public ClassName getPastTypeForDeclaredType(Map<String, List<Descriptor>> varMap, String key) {
        if (!varMap.containsKey(key))
            throw new UnsupportedOperationException("no value associated with key '" + key + "'");

        Descriptor descriptor=varMap.get(key).get(0);
        switch (descriptor.getDescriptorType()) {
            case ATTRIBUTE:
                AttributeDescriptor ad=((AttributeDescriptorList) descriptor).getItems().get(0);
                String hasType = ad.getType();
                if (hasType != null) {
                    return getPastClassForType(hasType);
                } else {
                    System.out.println("key is " + key);
                    System.out.println("decl is " + varMap);

                    throw new UnsupportedOperationException();
                }

            case NAME:
                NameDescriptor nd=(NameDescriptor) descriptor;
                String idType=nd.getType();
                if (idType==null) {
                    return ClassName.STRING;
                } else {
                    return getPastClassForType(idType);
                }
        }
        throw new UnsupportedOperationException("This exception is never reached");
    }


    public Class<?> getJavaTypeForDeclaredType(Map<String, List<Descriptor>> varMap, String key) {
       if (!varMap.containsKey(key))
           throw new UnsupportedOperationException("no value associated with key '" + key + "'");

        Descriptor descriptor=varMap.get(key).get(0);
        switch (descriptor.getDescriptorType()) {
            case ATTRIBUTE:
                AttributeDescriptor ad=((AttributeDescriptorList) descriptor).getItems().get(0);
                String hasType = ad.getType();
                if (hasType != null) {
                    return getClassForType(hasType);
                } else {
                    System.out.println("key is " + key);
                    System.out.println("decl is " + varMap);

                    throw new UnsupportedOperationException();
                }

            case NAME:
                NameDescriptor nd=(NameDescriptor) descriptor;
                String idType=nd.getType();
                if (idType==null) {
                    return String.class;
                } else {
                    return getClassForType(idType);
                }
        }
        throw new UnsupportedOperationException("This exception is never reached");
    }

    /**
     * T49 (H1): the PAST type of an in-JSON value's declared {@code @type}: {@code xsd:decimal} is a decimal and {@code xsd:date} a date,
     * where an ordinary variable of those types stays text ({@link #getPastClassForType}).
     */
    public ClassName getPastClassForInJsonType(String keyType) {
        return switch (keyType) {
            case "xsd:decimal" -> ClassName.DECIMAL;
            case "xsd:date" -> ClassName.DATE;
            default -> getPastClassForType(keyType);
        };
    }

    /** The PAST type of a declared {@code @type} such as {@code xsd:double} (public since T36: typed beans use it for in-JSON values). */
    public ClassName getPastClassForType(String keyType) {
        return switch (keyType) {
            case "xsd:int" -> INTEGER;
            case "xsd:long" -> ClassName.LONG;
            case "xsd:string" -> ClassName.STRING;
            case "xsd:boolean" -> ClassName.BOOLEAN;
            case "xsd:float" -> ClassName.FLOAT;
            case "xsd:double" -> ClassName.DOUBLE;
            case "xsd:dateTime" -> ClassName.STRING;
            case "xsd:date" -> ClassName.STRING;
            case "xsd:decimal" -> ClassName.STRING;   // T49: an ordinary variable's decimal is its text (an in-JSON one is a decimal: getPastClassForInJsonType)
            case "json" -> ClassName.STRING;
            default -> throw new UnsupportedOperationException("getPastClassForType " + keyType);
        };
    }
    private Class<? extends Serializable> getClassForType(String keyType) {
        return switch (keyType) {
            case "xsd:int" -> Integer.class;
            case "xsd:long" -> Long.class;
            case "xsd:string" -> String.class;
            case "xsd:boolean" -> Boolean.class;
            case "xsd:float" -> Float.class;
            case "xsd:double" -> Double.class;
            case "xsd:dateTime" -> String.class;
            case "xsd:date" -> String.class;
            case "xsd:decimal" -> String.class;   // T49: a decimal is a JSON string of plain digits
            case "json" -> String.class;
            default -> throw new UnsupportedOperationException("getClassForType " + keyType);
        };
    }

    public Class<?> getJavaDocumentTypeForDeclaredType(Map<String, List<Descriptor>> theVar, String key) {
        if (theVar.get(key).get(0) instanceof NameDescriptor) {
            return QualifiedName.class;
        } else {
            AttributeDescriptor ad=((AttributeDescriptorList) theVar.get(key).get(0)).getItems().get(0);
            if (ad == null) {
                System.out.println("key is " + key);
                System.out.println("decl is " + theVar);
                throw new UnsupportedOperationException();
            }
            String keyType=ad.getType();
            if (keyType != null) {
                switch (keyType) {
                    case "xsd:int":
                    case "xsd:long":
                    case "xsd:string":
                    case "xsd:boolean":
                    case "xsd:float":
                    case "xsd:double":
                    case "xsd:dateTime":
                    case "xsd:date":
                        return Object.class;
                    default:
                        throw new UnsupportedOperationException();
                }
            } else {
                System.out.println("key is " + key);
                System.out.println("decl is " + theVar);
                throw new UnsupportedOperationException("Null type");
            }
        }
    }

    public void generateSpecializedParameters(org.openprovenance.prov.template.compiler.past.Method method, Map<String, List<Descriptor>> theVars) {
        for (String key : theVars.keySet()) {
            if (theVars.get(key) != null) {
                method.PARAMETER(getPastTypeForDeclaredType(theVars, key), key);
            }
        }
    }



    public boolean isVariableDenotingQualifiedName(String key, Map<String, List<Descriptor>> theVar) {
        return theVar.containsKey(key) && theVar.get(key)!=null && theVar.get(key).get(0) instanceof NameDescriptor;
    }



    public String generateArgumentsListForCall(Map<String,String> translator, Map<String, List<Descriptor>> var) {
        boolean first = true;
        StringBuilder args = new StringBuilder();
        for (String key : var.keySet()) {
            if (!var.containsKey(key)) continue;
            if (var.get(key) == null) continue;

            if (first) {
                first = false;
            } else {
                args.append(", ");
            }
            String newName = key;
            if (translator != null) {
                final String tmp = translator.get(key);
                if (tmp != null) {
                    newName = tmp;
                }
            }
            args.append(newName);

        }
        return args.toString();
    }


    public void generateSpecializedParametersJavadoc(org.openprovenance.prov.template.compiler.past.Method builder, Map<String, List<Descriptor>> theVars, String functionDocumentation, String returnValue) {
        String docString = (functionDocumentation == null) ? "No @documentation." : functionDocumentation;
        String retString = (returnValue == null) ? "@return not documented." : returnValue;
        builder.COMMENT(docString);
        builder.COMMENT("\n\n");
        for (String key : theVars.keySet()) {
            final List<Descriptor> descriptors = theVars.get(key);
            if (descriptors == null) {
                // no parameter is generated for this variable (see
                // generateSpecializedParameters): a @param tag would not match any
                // method parameter and javadoc reports it as an error
                continue;
            }
            if (!descriptors.isEmpty()) {
                Descriptor descriptor=descriptors.get(0);
                String documentation0=descriptorUtils.getFromDescriptor(descriptor, AttributeDescriptor::getDocumentation, NameDescriptor::getDocumentation);
                String documentation = documentation0==null ? "-- no @documentation" : documentation0;
                String type0=descriptorUtils.getFromDescriptor(descriptor, AttributeDescriptor::getType, NameDescriptor::getType);
                String type = type0==null ? "xsd:string" : type0;
                builder.COMMENT("@param $N $L (expected type: $L)\n", key, documentation, type);
            } else {
                builder.COMMENT("@param $N -- no bindings schemas \n", key);
            }
        }
        builder.COMMENT(retString);

    }


    public String generateExampleForType(String declaredType, String varName, ProvFactory pFactory) {
        if (declaredType == null) {
            return "test1_" + varName;
        } else {
            switch (declaredType) {
                case "xsd:date":
                case "xsd:dateTime":
                    return pFactory.newTimeNow().toXMLFormat();

                case "xsd:float":
                    return "123.00f";
                case "xsd:int":
                    return "12345";
                default:
                    return "test2_" + varName;
            }
        }
    }

    /*
    public String createExamplar(Map<String, List<Descriptor>> theVars, String key, int num, ProvFactory pFactory) {


        List<Descriptor> descriptors = theVars.get(key);
        Descriptor descriptor = (descriptors == null) ? null : descriptors.get(0);
        String idType = (descriptor == null) ? null : descriptorUtils.getFromDescriptor(descriptor, AttributeDescriptor::getType, NameDescriptor::getType);
        Object examplar = (descriptor == null) ? null : descriptorUtils.getFromDescriptor(descriptor, AttributeDescriptor::getExamplar, NameDescriptor::getExamplar);


        if (examplar != null) {
            Class<?> declaredJavaType = getJavaTypeForDeclaredType(theVars, key);
            final String converter = getConverterForDeclaredType2(declaredJavaType);
            if (converter == null) {
                return "\"" + examplar.toString() + "\"";
            } else {
                return converter + "(" + examplar.toString() + ")";
            }
        } else {

            if (descriptor != null) {
                switch (descriptor.getDescriptorType()) {
                    case NAME:
                        String example = generateExampleForType(idType, key, pFactory);
                        Class<?> declaredJavaType = getJavaTypeForDeclaredType(theVars, key);
                        final String converter = getConverterForDeclaredType2(declaredJavaType);

                        if (converter == null) {
                            return "\"v" + num + "\"";
                        } else {
                            return converter + "(" + example + ")";
                        }
                    case ATTRIBUTE:
                        AttributeDescriptor ad = ((AttributeDescriptorList) descriptor).getItems().get(0);
                        String hasType = ad.getType();
                        if (hasType != null) {
                            switch (hasType) {
                                case "xsd:int":
                                    return "" + num;
                                case "xsd:long":
                                    return "" + num + "L";
                                case "xsd:string":
                                    return "\"v" + num + "\"";
                                case "xsd:boolean":
                                    return "true";
                                case "xsd:float":
                                    return "" + num + ".01f";
                                case "xsd:double":
                                    return "" + num + ".01d";
                                case "xsd:date":
                                case "xsd:dateTime":
                                    return "\"" + pFactory.newTimeNow().toXMLFormat() + "\"";
                                default:
                                    throw new UnsupportedOperationException();
                            }
                        } else {
                            System.out.println("key is " + key);
                            System.out.println("decl is " + theVars);

                            throw new UnsupportedOperationException("No type for " + key);
                        }
                    default:
                        throw new UnsupportedOperationException("This exception is never reached");
                }


            } else {
                System.out.println("key is " + key);
                System.out.println("decl is " + theVars);

                throw new UnsupportedOperationException("cannot find null descriptor here!!");
            }
        }
    }


     */

    public String getDeclaredType(Map<String, List<Descriptor>>  theVar, String key) {
        if (theVar.get(key).get(0) instanceof NameDescriptor) {
            return "prov:QualifiedName";
        } else {
            if (((AttributeDescriptorList)theVar.get(key).get(0)).getItems().get(0) == null) {
                System.out.println("key is " + key);
                System.out.println("decl is " + theVar);

                throw new UnsupportedOperationException();
            }
            String keyType=((AttributeDescriptorList)theVar.get(key).get(0)).getItems().get(0).getType();
            if (keyType==null) {
                System.out.println("key is " + key);
                System.out.println("decl is " + theVar);
                throw new IllegalStateException();
            } else {
                return keyType;
            }
        }
    }

    public String varPrefix(String localPart) {
        return "__var_" + localPart;
    }

    public String attPrefix(String localPart) {
        return "__att_" + localPart;
    }


    /*
    // TODO: make it work with past types
    public String getConverterForDeclaredType2(Class cl) {
        if (cl != null) {
            String keyType = cl.getName();
            switch (keyType) {
                case "java.lang.Integer":
                    return "Integer.valueOf";
                case "java.lang.Long":
                    return "Long.valueOf";
                case "java.lang.String":
                    return null;
                case "java.lang.Boolean":
                    return "Boolean.valueOf";
                case "java.lang.Float":
                    return "Float.valueOf";
                case "java.lang.Double":
                    return "Double.valueOf";
                default:
                    throw new UnsupportedOperationException();
            }
        } else {
            return null;
        }
    }

     */

    public Function<List<Expression>, Expression> getConverterForDeclaredType3(Class cl) {
        if (cl != null) {
            String keyType = cl.getName();
            return switch (keyType) {
                case "java.lang.Integer" -> (exprs) -> METHOD_CALL(INTEGER, "valueOf", exprs);
                case "java.lang.Long" -> (exprs) -> METHOD_CALL(ClassName.LONG, "valueOf", exprs);
                case "java.lang.String" -> null;
                case "java.lang.Boolean" -> (exprs) -> METHOD_CALL(ClassName.BOOLEAN, "valueOf", exprs);
                case "java.lang.Float" -> (exprs) -> METHOD_CALL(ClassName.FLOAT, "valueOf", exprs);
                case "java.lang.Double" -> (exprs) -> METHOD_CALL(ClassName.DOUBLE, "valueOf", exprs);
                default -> throw new UnsupportedOperationException();
            };
        } else {
            return null;
        }
    }


    /**
     * T53: the value of a variable of a template, of declared type cl, from an element of an array of objects that is not a
     * string: a number of the declared type, from any number, through {@code ((Number) value).doubleValue()},
     * {@code intValue()}, ..., since a record read from JSON has 16 (an Integer) for a float; a cast for another type.
     */
    public Expression fromRecordValue(Class<?> cl, ClassName pastType, Expression value) {
        String accessor = (cl == null) ? null : switch (cl.getName()) {
            case "java.lang.Integer" -> "intValue";
            case "java.lang.Long" -> "longValue";
            case "java.lang.Float" -> "floatValue";
            case "java.lang.Double" -> "doubleValue";
            default -> null;
        };
        if (accessor == null) {
            return CastExpression.CAST(pastType, value);
        }
        return METHOD_CALL(CastExpression.CAST(ClassName.NUMBER, value), accessor, List.of());
    }

    public String getConverterForDeclaredType(Class cl) {
        if (cl != null) {
            String keyType = cl.getName();
            switch (keyType) {
                case "java.lang.Integer":
                    return "toInt";
                case "java.lang.Long":
                    return "toLong";
                case "java.lang.String":
                    return null;
                case "java.lang.Boolean":
                    return "toBoolean";
                case "java.lang.Float":
                    return "toFloat";
                case "java.lang.Double":
                    return "toDouble";
                default:
                    throw new UnsupportedOperationException();
            }
        } else {
            return null;
        }
    }

    public String getResultSetMethodForClass(Class<?> cl) {
        if (cl != null) {
            String keyType = cl.getName();
            switch (keyType) {
                case "java.lang.Integer":
                    return "getInt";
                case "java.lang.Long":
                    return "getLong";
                case "java.lang.String":
                    return "getString";
                case "java.lang.Boolean":
                    return "getBoolean";
                case "java.lang.Float":
                    return "getFloat";
                case "java.lang.Double":
                    return "getDouble";
                default:
                    throw new UnsupportedOperationException("Unknown class " + keyType);
            }
        } else {
            return null;
        }
    }

    public com.squareup.javapoet.JavaFile specWithComment(com.squareup.javapoet.TypeSpec typeSpec, String templateName, String packge, StackTraceElement stackTraceElement) {
        return com.squareup.javapoet.JavaFile.builder(packge, typeSpec)
                .addFileComment("Generated automatically by ProvToolbox for template '$L'", templateName)
                .addFileComment("\nby class $L, method $L,\nin file $L, at line $L",
                        stackTraceElement.getClassName(), stackTraceElement.getMethodName(), stackTraceElement.getFileName(), stackTraceElement.getLineNumber())
                .build();
    }
    public com.squareup.javapoet.JavaFile specWithComment(com.squareup.javapoet.TypeSpec typeSpec, TemplatesProjectConfiguration configs, String packge, StackTraceElement stackTraceElement) {
        return com.squareup.javapoet.JavaFile.builder(packge, typeSpec)
                .addFileComment("Generated automatically by ProvToolbox for template configuration '$L'", configs.name)
                .addFileComment("\nby class $L, method $L,\nin file $L, at line $L",
                        stackTraceElement.getClassName(), stackTraceElement.getMethodName(), stackTraceElement.getFileName(), stackTraceElement.getLineNumber())
                .build();
    }



    /*
    public JavaFile specWithComment(TypeSpec typeSpec, String templateName, String packge, String className) {
        return JavaFile.builder(packge, typeSpec)
                .addFileComment("Generated Automatically by ProvToolbox ($N) for template $N", className, templateName)
                .build();
    }

     */

    public String pySpecWithComment(String templateName, StackTraceElement stackTraceElement) {
        return "Generated automatically by ProvToolbox for template '" + templateName + "'\n"
                + "by class " + stackTraceElement.getClassName()
                + ", method " + stackTraceElement.getMethodName()
                + ", \nin file " + stackTraceElement.getFileName()
                + ", at line $L " + stackTraceElement.getLineNumber();
    }
    public String pySpecWithComment(TemplatesProjectConfiguration configs, StackTraceElement stackTraceElement) {
        return "Generated automatically by ProvToolbox for template configuration '" + configs.name + "'\n"
                + "by class " + stackTraceElement.getClassName()
                + ", method " + stackTraceElement.getMethodName()
                + ", \nin file " + stackTraceElement.getFileName()
                + ", at line $L " + stackTraceElement.getLineNumber();
    }

    public void specWithComment(MethodSpec.Builder mspec) {
        if (debugComment) {
            StackTraceElement stackTraceElement = previousMethodAndLine();
            mspec.addComment("Generated by class $L, method $L",
                    stackTraceElement.getClassName(), stackTraceElement.getMethodName());
            mspec.addComment("in file $L, at line $L",
                    stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        }
    }

    public void debugFileLocation(org.openprovenance.prov.template.compiler.past.Iterator method) {
        if (debugComment) {
            StackTraceElement stackTraceElement = previousMethodAndLine();
            method.COMMENT("Generated by class $L, method $L",
                    stackTraceElement.getClassName(), stackTraceElement.getMethodName());
            method.COMMENT("in file $L, at line $L",
                    stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        }
    }
    public void debugFileLocation(org.openprovenance.prov.template.compiler.past.Method method) {
        if (debugComment) {
            StackTraceElement stackTraceElement = previousMethodAndLine();
            method.COMMENT(true, "Generated by class $L, method $L",
                    stackTraceElement.getClassName(), stackTraceElement.getMethodName());
            method.COMMENT(true, "in file $L, at line $L",
                    stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        }
    }
    public void debugFileLocation(org.openprovenance.prov.template.compiler.past.Constructor constructor) {
        if (debugComment) {
            StackTraceElement stackTraceElement = previousMethodAndLine();
            constructor.COMMENT(true, "Generated by class $L, constructor $L",
                    stackTraceElement.getClassName(), stackTraceElement.getMethodName());
            constructor.COMMENT(true, "in file $L, at line $L",
                    stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        }
    }


    public void specWithJavaDoc(MethodSpec.Builder mspec) {
        if (debugComment) {
            StackTraceElement stackTraceElement = previousMethodAndLine();
            mspec.addJavadoc("Generated by class $L, method $L",
                    stackTraceElement.getClassName(), stackTraceElement.getMethodName());
            mspec.addJavadoc("in file $L, at line $L",
                    stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        }
    }
    public StackTraceElement thisMethodAndLine() {
        RuntimeException exception = new RuntimeException();
        return exception.getStackTrace()[1];
    }
    static public StackTraceElement previousMethodAndLine() {
        RuntimeException exception = new RuntimeException();
        return exception.getStackTrace()[2];
    }

    /*
    public ClassName getClass(String name, Locations locations) {
        return ClassName.get(locations.getFilePackage(name), name);
    }



    public ClassName getClass(String configName, String name, Locations locations) {
        return ClassName.get(locations.getFilePackage(configName, name), name);
    }  */

    public PastFactory getPastFactory() {
        return pastFactory;
    }

    public ProvFactory getpFactory() {
        return pFactory;
    }
}
