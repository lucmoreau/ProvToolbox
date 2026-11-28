package org.openprovenance.prov.template.compiler;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.apache.commons.lang3.tuple.Pair;
import org.openprovenance.prov.model.ProvFactory;
import org.openprovenance.prov.template.compiler.common.BeanKind;
import org.openprovenance.prov.template.compiler.common.Constants;
import org.openprovenance.prov.template.compiler.configuration.Locations;
import org.openprovenance.prov.template.compiler.configuration.SpecificationFile;
import org.openprovenance.prov.template.compiler.configuration.TemplatesProjectConfiguration;
import org.openprovenance.prov.template.compiler.past.*;
import org.openprovenance.prov.template.compiler.sql.CompilerSqlComposer;
import org.openprovenance.prov.template.compiler.util.CompilerException;
import org.openprovenance.prov.template.descriptors.*;
import tools.jackson.core.JacksonException;

import javax.lang.model.element.Modifier;
import java.io.*;
import java.lang.Class;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.openprovenance.prov.template.compiler.ConfigProcessor.*;

import static org.openprovenance.prov.template.compiler.common.CompilerCommon.generateUnsupportedException;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generateJava;
import static org.openprovenance.prov.template.compiler.configuration.SpecificationFile.generatePython;
import static org.openprovenance.prov.template.compiler.past.BinaryOp.BINARY_OP;
import static org.openprovenance.prov.template.compiler.past.Constant.CONSTANT;
import static org.openprovenance.prov.template.compiler.past.Field.FIELD;
import static org.openprovenance.prov.template.compiler.past.IfStatement.IF;
import static org.openprovenance.prov.template.compiler.past.Method.METHOD;
import static org.openprovenance.prov.template.compiler.past.MethodCall.METHOD_CALL;
import static org.openprovenance.prov.template.compiler.past.Parameter.PARAMETER;
import static org.openprovenance.prov.template.compiler.past.Return.RETURN;
import static org.openprovenance.prov.template.compiler.past.Variable.VARIABLE;
import static org.openprovenance.prov.template.compiler.past.Variable.VariableKind.FIELD_VARIABLE;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.STRING;
import static org.openprovenance.prov.template.compiler.past.type.ClassName.STRING_BUILDER;
import static org.openprovenance.prov.template.compiler.sql.CompilerSqlComposer.getTheSqlType;

public class CompilerSQL {
    public static final String SMALL_INDENTATION = "  ";
    private final CompilerUtil compilerUtil;
    private final ProvFactory pFactory;
    private final PastFactory pastFactory;
    ObjectMapper om = JsonMapper.builderWithJackson2Defaults().build();
    private final String tableKey;

    public CompilerSQL(ProvFactory pFactory, String tableKey) {
        this.tableKey=tableKey;
        this.compilerUtil=new CompilerUtil(pFactory);
        this.pastFactory=compilerUtil.getPastFactory();
        this.pFactory=pFactory;
    }


    public void generateSQLEnd(String sqlFile, String root_dir, Set<String> referencedSqlTables) {

        checkSQLtables(referencedSqlTables,declaredSqlTables);

        new File(root_dir).mkdirs();

        final String path = root_dir + "/" + sqlFile;


        try {
            PrintStream ps=new PrintStream(new FileOutputStream(path));
            for (String k: primitiveDeclarations.keySet()) {
                ps.println(primitiveDeclarations.get(k));
                ps.println("\n\n");
            }

            for (String k: typeDeclarations.keySet()) {
                ps.println(typeDeclarations.get(k));
                ps.println("\n\n");
            }

            for (String k: tableDeclarations.keySet()) {
                ps.println(tableDeclarations.get(k));
                ps.println("\n\n");
            }

            // T31 (R9): the pseudonym checks, after the tables they constrain; absent when no variable is pseudonymised
            for (String k: privacyDeclarations.keySet()) {
                ps.println(privacyDeclarations.get(k));
                ps.println("\n\n");
            }

            for (String k: functionDeclarations.keySet()) {
                ps.println(functionDeclarations.get(k));
                ps.println("\n\n");
            }

            for (String k: arrayFunctionDeclarations.keySet()) {
                ps.println(arrayFunctionDeclarations.get(k));
                ps.println("\n\n");
            }


            ps.close();

        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void checkSQLtables(Set<String> referencedSqlTables, Set<String> declaredSqlTables) {
        // compare referenced and declared sql tables
        Set<String> undeclaredTables=new HashSet<>(referencedSqlTables);
        if (declaredSqlTables!=null) undeclaredTables.removeAll(declaredSqlTables);
        Set<String> unreferencedTables=(declaredSqlTables==null)?new HashSet<>():new HashSet<>(declaredSqlTables);
        unreferencedTables.removeAll(referencedSqlTables);
        if (!undeclaredTables.isEmpty()) {
            System.out.println("referenced " + referencedSqlTables);
            System.out.println("declared " + declaredSqlTables);
            throw new CompilerException("Undeclared tables: " + undeclaredTables);
        }
        if (!unreferencedTables.isEmpty()) {
            System.out.println("referenced " + referencedSqlTables);
            System.out.println("declared " + declaredSqlTables);
            throw new CompilerException("Unreferenced tables: " + unreferencedTables);
        }
    }


    private final Map<String,String> tableDeclarations         = new LinkedHashMap<>();
    private final Map<String,String> functionDeclarations      = new LinkedHashMap<>();
    private final Map<String,String> primitiveDeclarations     = new LinkedHashMap<>();
    private final Map<String,String> typeDeclarations          = new LinkedHashMap<>();
    private final Map<String,String> arrayFunctionDeclarations = new LinkedHashMap<>();


    public void generateSQL(String templateName, TemplateBindingsSchema templateBindingsSchema) {

        StringBuilder res= new StringBuilder();


        Map<String, List<Descriptor>> var = templateBindingsSchema.getVar();

        if (debugComment) res.append("-- Generated by method ").append(getClass().getName()).append(".generateSQL()\n");

        res.append("\n").append("CREATE TABLE IF NOT EXISTS ").append(templateName).append("\n(\n");

        res.append(SMALL_INDENTATION).append(tableKey).append(" SERIAL");

        String documentation=null;

        for (String key: descriptorUtils.fieldNames(templateBindingsSchema) /* T31 (D5): a transient column stays, never written */) {

            res.append(",\n");

            String sqlTypeFromJava = convertToSQLType(compilerUtil.getJavaTypeForDeclaredType(var, key).getName());

            final String sqlType = descriptorUtils.getSqlType(key, templateBindingsSchema);
            if (sqlType !=null && !sqlType.equals(Constants.NULLABLE_TEXT) && !sqlType.equals(Constants.NON_NULLABLE_TEXT)) {
                sqlTypeFromJava=sqlType;
            }

            Descriptor entry=var.get(key).get(0);
            documentation = retrieveDocumentation(entry);

            if (documentation!=null)  res.append(SMALL_INDENTATION).append(SMALL_INDENTATION).append("--  ").append(documentation).append("\n");
            res.append(SMALL_INDENTATION).append(sqlify(key)).append(" ").append(sqlTypeFromJava);
        }

        res.append("\n);\n\n");

        tableDeclarations.put(templateName, res.toString());

        String privacy = generatePrivacyConstraints(templateName, templateBindingsSchema);
        if (privacy != null) privacyDeclarations.put(templateName, privacy);

        generateSqlTypeDeclaration(templateName, templateBindingsSchema, var);

    }

    /**
     * T31 (R9, D5, Ruling 1): the database side of the data-protection annotations, each check written inline from the
     * method's definition fixed at generation, in a constraint named by the definition's digest and commented with method
     * and digest. No shared, replaceable function: a check changes only by DDL on the table, under a new name.
     * {@code NOT VALID}: rows written before are not re-checked, so a legacy store keeps its past records.
     * <ul>
     *     <li>a pseudonymised column: its method's form ({@code <table>_<col>_p<digest>});</li>
     *     <li>a transient column its method doesn't store (D5): the column stays, never written, and
     *     {@code CHECK (col IS NULL)} ({@code <table>_<col>_t<digest>}) refuses a writer that bypasses the generated
     *     code; the column's comment says why it is empty.</li>
     * </ul>
     * Before adding its constraint, a column drops those an earlier definition left ({@code <table>_<col>_[pt]<12 hex>}).
     */
    public String generatePrivacyConstraints(String templateName, TemplateBindingsSchema templateBindingsSchema) {
        StringBuilder res = new StringBuilder();
        for (String key: descriptorUtils.fieldNames(templateBindingsSchema)) {
            Optional<EffectivePrivacy> p = descriptorUtils.getPrivacy(key, templateBindingsSchema);
            if (p.isEmpty()) continue;
            EffectivePrivacy ep = p.get();
            if (ep.isTransient() && ep.keeps(EffectivePrivacy.Place.STORE)) continue;   // stored as any column
            String col = sqlify(key);
            String base = constraintBase(templateName, col);
            String name = base + (ep.isPseudonym() ? "p" : "t") + ep.digest.substring(0, 12);
            String check = ep.isTransient() ? col + " IS NULL"
                    : (ep.sql != null) ? ep.sql.replaceAll("\\bv\\b", col)
                    : col + " IS NULL OR " + col + " ~ " + sqlLiteral(ep.pattern);
            if (res.length() == 0 && debugComment) res.append("-- Generated by method ").append(getClass().getName()).append(".generatePrivacyConstraints()\n");
            res.append("-- T31: ").append(templateName).append(".").append(key).append(" is ").append(ep).append("\n");
            res.append(dropEarlierConstraints(templateName, base, name));
            res.append("ALTER TABLE ").append(templateName).append(" DROP CONSTRAINT IF EXISTS ").append(name).append(";\n");
            res.append("ALTER TABLE ").append(templateName).append(" ADD CONSTRAINT ").append(name)
               .append(" CHECK (").append(check).append(") NOT VALID;\n");
            res.append("COMMENT ON CONSTRAINT ").append(name).append(" ON ").append(templateName)
               .append(" IS ").append(sqlLiteral(ep.method + " sha256:" + ep.digest)).append(";\n");
            if (ep.isTransient()) {
                res.append("COMMENT ON COLUMN ").append(templateName).append(".").append(col).append(" IS ")
                   .append(sqlLiteral(ep + ": never written; values from before the annotation are the application's to migrate")).append(";\n");
            }
            res.append("\n");
        }
        return res.length() == 0 ? null : res.toString();
    }

    /** {@code <table>_<column>_}, kept within PostgreSQL's 63 characters together with a kind letter and a 12-character digest. */
    /**
     * The block dropping the constraints an earlier definition of a column left ({@code <base>[pt]<12 hex>}), all but
     * {@code name}. The constraint names are written unquoted, so PostgreSQL holds them in lower case: the match is on the
     * lower-cased base and name, or a camelCase column ({@code buyerId}) would never find its earlier constraints, and each
     * change of its privacy method would leave one more behind.
     */
    public static String dropEarlierConstraints(String templateName, String base, String name) {
        return "DO $$ DECLARE c record; BEGIN\n"
                + "  FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = '" + templateName + "'::regclass\n"
                + "             AND conname ~ " + sqlLiteral("^" + base.toLowerCase(Locale.ROOT) + "[pt][0-9a-f]{12}$")
                + " AND conname <> " + sqlLiteral(name.toLowerCase(Locale.ROOT)) + " LOOP\n"
                + "    EXECUTE format('ALTER TABLE " + templateName + " DROP CONSTRAINT %I', c.conname);\n"
                + "  END LOOP;\n"
                + "END $$;\n";
    }

    public static String constraintBase(String table, String column) {
        String base = table + "_" + column + "_";
        if (base.length() + 13 <= 63) return base;
        String h = Integer.toHexString((table + "_" + column).hashCode());
        return base.substring(0, 63 - 13 - h.length() - 1) + h + "_";
    }

    static String sqlLiteral(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    private void generateSqlTypeDeclaration(String templateName, TemplateBindingsSchema templateBindingsSchema, Map<String, List<Descriptor>> var) {
        boolean first;
        StringBuilder res2= new StringBuilder();
        first=true;

        if (debugComment) res2.append("\n-- Generated by method ").append(getClass().getName()).append(".generateSqlTypeDeclaration()");

        String templateNameType=templateName+SUFFIX_TYPE;
        ensureNoSQLClashForTypes(templateNameType,templateBindingsSchema);

        res2.append("\nDROP TYPE IF EXISTS ").append(templateNameType).append(" CASCADE;\n");
        res2.append("CREATE TYPE ").append(templateNameType).append(" AS ");
        res2.append(" (\n");
        for (String key: descriptorUtils.fieldNames(templateBindingsSchema) /* T31 (D5): the type keeps the column too */) {
            first=sepIfNotFirst(res2,first,",\n");
            final String sqlType=getTheSqlType(compilerUtil,key,templateBindingsSchema,var);
            String sqlifiedKey = sqlify(key);
            if (!key.equals(sqlifiedKey))
                ensureNoSQLClassForColumns(sqlifiedKey,templateBindingsSchema);
            res2.append(SMALL_INDENTATION).append(sqlifiedKey).append( " ").append(sqlType);
        }
        res2.append("\n );\n");

        typeDeclarations.put(templateName, res2.toString());
    }

    public void ensureNoSQLClassForColumns(String sqlifiedKey, TemplateBindingsSchema templateBindingsSchema) {
        for (String key: descriptorUtils.fieldNames(templateBindingsSchema)) {
            if (sqlifiedKey.equals(key)) {
                throw new CompilerException("Cannot use reserved column '" + key + "' in template " + templateBindingsSchema.getTemplate());
            }
        }
    }

    public void ensureNoSQLClashForTypes(String var, TemplateBindingsSchema templateBindingsSchema) {
        if (templateBindingsSchema.getVar().containsKey(var)) {
            throw new CompilerException("Cannot use reserved word '" + var + "' as a field name in template " + templateBindingsSchema.getTemplate());
        }
    }


    private String retrieveDocumentation(Descriptor entry) {
        return descriptorUtils.getFromDescriptor(entry, AttributeDescriptor::getDocumentation,NameDescriptor::getDocumentation);
    }

    public void generateSQLstatements(org.openprovenance.prov.template.compiler.past.Class clazz, String templateName, TemplateBindingsSchema bindingsSchema, BeanKind beanKind) {

        StringBuffer sb=new StringBuffer();
        getInsertStringAndCount(templateName,descriptorUtils.storedFieldNames(bindingsSchema) /* T31 */,sb);

        clazz.FIELDS(FIELD("_sqlInsert1", STRING).MODIFIERS(Modifier.PRIVATE, Modifier.STATIC).INITIALIZER(CONSTANT(sb.toString())));

        clazz.METHOD(generateSQLInsert(templateName,beanKind));
        clazz.METHOD(generateSQLInsertStatement(templateName, bindingsSchema,beanKind));
    }




    public SpecificationFile generateSQLInterface(TemplatesProjectConfiguration configs, Locations locations, String fileName) {
        StackTraceElement stackTraceElement=compilerUtil.thisMethodAndLine();

        org.openprovenance.prov.template.compiler.past.Class pastClass = pastFactory.INTERFACE("SQL")
                .MODIFIERS(Modifier.PUBLIC);

        Method method1 = METHOD("getSQLInsert")
                .MODIFIERS(Modifier.PUBLIC, Modifier.ABSTRACT)
                .RETURNS(STRING);
        pastClass.METHOD(method1);

        Method method2 = METHOD("getSQLInsertStatement")
                .MODIFIERS(Modifier.PUBLIC, Modifier.ABSTRACT)
                .RETURNS(STRING);
        pastClass.METHOD(method2);

        String myPackage=locations.getFilePackage(configs.name,fileName);
        String directory=locations.convertToDirectory(myPackage);

        Supplier<Boolean> pythonGenerator=() -> generatePython(pastClass, myPackage, locations, stackTraceElement);
        Supplier<Boolean> javaGenerator = () -> generateJava(pastClass, myPackage, configs, directory, stackTraceElement, compilerUtil);

        return new SpecificationFile(javaGenerator,pythonGenerator);
    }


    public Method generateSQLInsert(String template, BeanKind beanKind) {
        Method method = METHOD("getSQLInsert")
                .MODIFIERS(Modifier.PUBLIC)
                .RETURNS(STRING);
        compilerUtil.debugFileLocation(method);
        if (beanKind.equals(BeanKind.COMPOSITE)) {
            generateUnsupportedException(method);
        } else {
            method.BODY(RETURN(VARIABLE("_sqlInsert1", FIELD_VARIABLE)));
        }
        return method;
    }

    public Method generateSQLInsertStatement(String template, TemplateBindingsSchema bindingsSchema, BeanKind beanKind) {
        Method builder = METHOD("getSQLInsertStatement")
                .MODIFIERS(Modifier.PUBLIC)
                .RETURNS(STRING);
        compilerUtil.debugFileLocation(builder);
        if (beanKind.equals(BeanKind.COMPOSITE)) {
            generateUnsupportedException(builder);
        } else {
            Collection<String> variables = descriptorUtils.storedFieldNames(bindingsSchema) /* T31 */;
            StringBuffer sb = new StringBuffer();
            int count = getInsertStringAndCount(template, variables, sb);
            boolean first;
            sb = new StringBuffer();
            sb.append(" VALUES (");
            first = true;
            for (int i = 0; i < count; i++) {
                if (first) {
                    first = false;
                } else {
                    sb.append(", ");
                }
                sb.append("?");
            }
            sb.append(");");
            builder.BODY(RETURN(CONSTANT("_sqlInsert1" + sb.toString())));
        }
        return builder;
    }

    public int getInsertStringAndCount(String template, Collection<String> variables, StringBuffer sb) {
        sb.append("INSERT INTO  ");
        sb.append(template);
        sb.append(" (");


        boolean first=true;
        int count=0;

        for (String key: variables) {
            if (first) {
                first=false;
            } else {
                sb.append(", ");
            }
            sb.append(sqlify(key));
            count++;
        }

        sb.append(")");
        return count;
    }
    
    static Map<String,String> nameMap=initNameMap();

    static public Map<String, String> initNameMap() {
        Map<String,String> res=new HashMap<>();
        res.put("order", "_order");
        res.put("end", "_end");
        res.put("start", "_start");
        return res;
    }

    static public String sqlify(String key) {
        return nameMap.getOrDefault(key,key);
    }


    static public String convertToSQLType(String name) {
        switch (name) {
            case "java.lang.String":
                return "TEXT";
            case "java.lang.Integer":
                return "INT";
            case "java.lang.Float":
                return "FLOAT";
            case "java.lang.Double":
                return "double precision";
            case "java.lang.Boolean":
                return "BOOLEAN";
        }
        throw new UnsupportedOperationException("conversion to SQL type " + name);
    }


    private final boolean debugComment=true;


    public Method generateSqlTupleMethod(String template, TemplateBindingsSchema bindingsSchema)  {
        Method method
                = METHOD(compilerUtil.sqlName(template))
                .MODIFIERS(Modifier.PUBLIC)
                .RETURNS(org.openprovenance.prov.template.compiler.past.type.ClassName.VOID);
        String var = "sb";
        compilerUtil.debugFileLocation(method);


        Map<String, List<Descriptor>> theVar = bindingsSchema.getVar();
        Collection<String> fieldNames = descriptorUtils.fieldNames(bindingsSchema);

        method.PARAMETER(STRING_BUILDER, var);
        method.PARAMETERS(fieldNames.stream()
                .map(key -> PARAMETER("__" + key, compilerUtil.getPastTypeForDeclaredType(theVar, key)))
                .collect(Collectors.toList()));


        String constant = "(";
        boolean first=true;
        for (String key: descriptorUtils.storedFieldNames(bindingsSchema)) { // T31: parameters are all the fields, the tuple only those stored
            final String newName = "__" + key;
            final Class<?> clazz = compilerUtil.getJavaTypeForDeclaredType(theVar, key);
            final boolean isQualifiedName = compilerUtil.isVariableDenotingQualifiedName(key,theVar);

            if (first) {
                first=false;
            } else {
                constant = constant + ',';
            }
            method.BODY(METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT(constant))));
            constant = "";

            if (String.class.equals(clazz)) {

                boolean doEscape=false;
                if (!isQualifiedName) {
                    Descriptor descriptor = theVar.get(key).get(0);
                    doEscape = ((AttributeDescriptorList)descriptor).getItems().get(0).getEscape() != null;
                    if (doEscape) {
                        //foundEscape=true;
                    }
                }

                method.BODY(IF(BINARY_OP(VARIABLE(newName), "==", Constant.getNull()))
                        .THEN(METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT("''")))) // is it correct, or should it be null?
                        .ELSE(
                                METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT("'"))),

                                (doEscape)
                                        ?
                                        METHOD_CALL(VARIABLE(var),
                                                "append",
                                                List.of(METHOD_CALL(org.openprovenance.prov.template.compiler.past.type.ClassName.get("StringEscapeUtils","org.openprovenance.apache.commons.lang"),
                                                        "escapeJavaScript",
                                                        List.of(VARIABLE(newName)))))
                                        :
                                        METHOD_CALL(VARIABLE(var), "append", List.of(VARIABLE(newName))),


                                METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT("'")))));
            } else {
                method.BODY(IF(BINARY_OP(VARIABLE(newName), "==", Constant.getNull()))
                        .THEN(METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT("''"))))  // is it correct, or should it be null?
                        .ELSE(METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT(constant))),
                                METHOD_CALL(VARIABLE(var), "append", List.of(VARIABLE(newName)))));

            }
        }
        method.BODY(METHOD_CALL(VARIABLE(var), "append", List.of(CONSTANT(")"))));

        return method;
    }

    Set<String> declaredSqlTables=new HashSet<>();
    final Map<String, String> privacyDeclarations = new LinkedHashMap<>();

    public void generateSQLPrimitiveTables(Map<String, Map<String, String>> sqlTables, TemplateBindingsSchema bindingsSchema) {
        if (sqlTables !=null) {
            declaredSqlTables.addAll( sqlTables.keySet());
            for (String table: sqlTables.keySet()) {

                StringBuilder res= new StringBuilder();
                boolean first=true;

                if (debugComment) res.append("-- Generated by method ").append(getClass().getName()).append(".generateSQLPrimitiveTables()\n");

                res.append("\nCREATE TABLE IF NOT EXISTS ").append(table);
                res.append(" (\n");
                Map<String,String> sqlTable= sqlTables.get(table);
                for (String key: sqlTable.keySet()) {
                    first=sepIfNotFirst(res,first,",\n");
                    res.append(SMALL_INDENTATION).append(key).append( " ").append(sqlTable.get(key));
                }
                res.append("\n );\n");

                primitiveDeclarations.put(table, res.toString());

            }

        }

    }

    /* Method that generates the following table declaration for the template transforming_composite:

    CREATE TABLE IF NOT EXISTS plead_transforming_composite_linker
        (
          ID SERIAL,
            --  The file resulting from transformation
          composite INT,
          --  The file that was transformed
          simple INT,
          created_at timestamp with time zone NOT NULL DEFAULT NOW()
        );
     */

    public void generateSQLCompositeAndLinkerTable(String templateName, String templateFullyQualifiedName, String consistOf, Locations locations) {
        StringBuilder res = new StringBuilder();
        boolean first = true;

        if (debugComment)
            res.append("-- Generated by method ").append(getClass().getName()).append(".generateSQLCompositeAndLinkerTable()\n");
        res.append("\nCREATE TABLE IF NOT EXISTS ").append(templateName).append(LINKER_SUFFIX);
        res.append(" (\n");
        res.append(SMALL_INDENTATION).append(tableKey).append(" SERIAL").append(",\n");
        res.append(SMALL_INDENTATION).append("--  The file resulting from transformation").append("\n");
        res.append(SMALL_INDENTATION).append("composite INT").append(",\n");
        res.append(SMALL_INDENTATION).append("--  The file that was transformed").append("\n");
        res.append(SMALL_INDENTATION).append("simple INT").append(",\n");
        res.append(SMALL_INDENTATION).append("created_at timestamp with time zone NOT NULL DEFAULT NOW()");
        res.append("\n);\n\n");

        tableDeclarations.put(templateName + LINKER_SUFFIX, res.toString());
        locations.addLinkerTableDeclaration(templateFullyQualifiedName, templateName + LINKER_SUFFIX, consistOf);

        try {
            System.out.println("Generated linker table for " + om.writeValueAsString(locations.getLinkerTableDeclarations()));
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public void generateAccessControlTables(){
        StringBuilder res = new StringBuilder();
        if (debugComment)
            res.append("-- Generated by method ").append(getClass().getName()).append(".generateAccessControlTables()\n");

        res.append("\n" +
                "CREATE TABLE IF NOT EXISTS record_index\n" +
                "(\n" +
                "  ID SERIAL,\n" +
                "  key INT,\n" +
                "  table_name TEXT,\n" +
                "  principal TEXT,\n" +
                "  hash jsonb,\n" +
                "  created_at timestamp with time zone NOT NULL DEFAULT NOW(),\n" +
                "  submission_key TEXT\n" +
                ");\n" +
                "\n" +
                // Idempotency for statement POSTs: pre-existing databases gain the
                // column idempotently; the partial unique index turns a duplicate
                // keyed submission into a unique violation that aborts the whole
                // composed statement (the template insert rides the same statement).
                // Keyless submissions render NULL, which the index ignores.
                "ALTER TABLE record_index \n" +
                "ADD COLUMN IF NOT EXISTS submission_key TEXT;\n" +
                "\n" +
                "CREATE UNIQUE INDEX IF NOT EXISTS record_index_submission_key\n" +
                "ON record_index (submission_key) WHERE submission_key IS NOT NULL;\n" +
                "\n" +
                // Every write through the template service ends with
                // TemplateQuery.updateHash — UPDATE record_index … WHERE key=? AND
                // principal=? (AND table_name=?) — and the hash lookup for a replayed
                // submission reads the same predicate. Without this index that is a
                // seq scan of the whole table per insert (measured at 2 M rows: ~80 ms
                // of CPU each, the backend at 98 % under two parallel closes; with it,
                // an index scan at 0.02 ms and a per-element service cost of ~200 ms
                // falling to ~5 ms). Idempotent, so a store that already carries the
                // index under this name is untouched.
                "CREATE INDEX IF NOT EXISTS ix_record_index_key_table_principal\n" +
                "ON record_index (key, table_name, principal);\n" +
                "\n" +
                "\n" +
                "CREATE TABLE IF NOT EXISTS access_control\n" +
                "(\n" +
                "  ID SERIAL,\n" +
                "  record INT,\n" +
                "  authorized TEXT\n" +
                ");\n" +
                "\n" +
                "ALTER TABLE record_index \n" +
                "DROP CONSTRAINT IF EXISTS record_index_pkey CASCADE;\n" +
                "\n" +
                "\n" +
                "ALTER TABLE record_index \n" +
                "ADD CONSTRAINT record_index_pkey\n" +
                "PRIMARY KEY (ID);\n" +
                "\n" +
                "\n" +
                "ALTER TABLE access_control \n" +
                "DROP CONSTRAINT IF EXISTS fk_access_control_record CASCADE;\n" +
                "\n" +
                "\n" +
                "ALTER TABLE access_control \n" +
                "ADD CONSTRAINT fk_access_control_record \n" +
                "FOREIGN KEY (record) \n" +
                "REFERENCES record_index (ID)\n" +
                "ON DELETE CASCADE;\n" );

        tableDeclarations.put("access-control", res.toString());

    }




    /*

    private String convertToTypeDeclarationOnly(String s) {
        return s.replace(" NOT NULL DEFAULT NOW()","");  //FIXME: make this more robust (Maybe introduce initialization field in the declaration, to separate from type declaration)
    }


     */


    public void generateSQLInsertFunction(String jsonschema, String templateName, String templateFullyQualifiedName, Locations locations, String consistOf, String root_dir, TemplateBindingsSchema templateBindingsSchema, List<String> shared, Map<String, Map<String, Map<String, String>>> inputOutputMaps, List<String> search) {
        new CompilerSqlComposer(pFactory, tableKey, functionDeclarations,arrayFunctionDeclarations).generateSQLInsertFunction(jsonschema,templateName, consistOf, locations, root_dir,templateBindingsSchema,shared);

        if (shared!=null && !shared.isEmpty()) {
            new CompilerSqlComposer(pFactory, tableKey, functionDeclarations,arrayFunctionDeclarations).generateInsertIntoSharedRelation(templateName, templateBindingsSchema, shared);
            new CompilerSqlComposer(pFactory, tableKey, functionDeclarations,arrayFunctionDeclarations).generateSQLInsertArrayFunction(templateName, consistOf, locations, templateBindingsSchema, shared);
            new CompilerSqlComposer(pFactory, tableKey, functionDeclarations,arrayFunctionDeclarations).generateSQLInsertCompositeAndLinkerFunction(templateName, consistOf, locations, templateBindingsSchema, shared);

            if (consistOf!=null) {
                generateSQLCompositeAndLinkerTable(templateName, templateFullyQualifiedName, consistOf, locations);
            }
        }

        generateAccessControlTables();

        if (search!=null) {
            for (String baseRelation : search) {

                List<Pair<String, String>> templatesWithBaseRelation = getTemplatesWithBaseRelation(baseRelation, inputOutputMaps);
                // group by first element in the pair, and associated it with a list of the second element in the pair
                Map<String, List<String>> groupedTemplatesWithBaseRelation = templatesWithBaseRelation.stream().collect(Collectors.groupingBy(Pair::getLeft, Collectors.mapping(Pair::getRight, Collectors.toList())));

              //  System.out.println("######## groupedTemplatesWithBaseRelation=" + groupedTemplatesWithBaseRelation);

        /*
        List<Pair<String, String>> templates = List.of(
                Pair.of("plead_transforming", "transforming"),
                Pair.of("plead_filtering", "filtering")
        );

         */
                new CompilerSqlComposer(pFactory, tableKey, functionDeclarations, arrayFunctionDeclarations)
                        .generateSQLSearchRecordFunction(baseRelation, groupedTemplatesWithBaseRelation, templateName, locations, consistOf, root_dir, templateBindingsSchema, shared);
                new CompilerSqlComposer(pFactory, tableKey, functionDeclarations, arrayFunctionDeclarations)
                        .generateSQLSearchRecordByIdFunction(baseRelation, groupedTemplatesWithBaseRelation, templateName, locations, consistOf, root_dir, templateBindingsSchema, shared);

            }
        }

    }

    public List<Pair<String, String>> getTemplatesWithBaseRelation(String baseRelation, Map<String, Map<String, Map<String, String>>> inputOutputMaps) {
        List<Pair<String, String>> templates2=new LinkedList<>();
        if (inputOutputMaps !=null) {
            for (String key: inputOutputMaps.keySet()) {
                Map<String, Map<String, String>> map = inputOutputMaps.get(key);
                for (String template: map.keySet()) {
                    Map<String, String> map2 = map.get(template);
                    for (String property: map2.keySet()) {
                        if (map2.get(property).equals(baseRelation)) {
                            templates2.add(Pair.of(template,property));
                        }
                    }
                }
            }
        }
        return templates2;
    }


    /*
        private boolean sepIfNotFirst(StringBuilder res, boolean first) {
            return sepIfNotFirst(res,first,", ");
        }


     */
    private boolean sepIfNotFirst(StringBuilder res, boolean first, String sep) {
        if (first) {
            first = false;
        } else {
            res.append(sep);
        }
        return first;
    }


}