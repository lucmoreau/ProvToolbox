package org.openprovenance.prov.template.log2prov;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiFunction;
import tools.jackson.databind.json.JsonMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openprovenance.prov.model.Document;

import tools.jackson.databind.ObjectMapper;
import org.openprovenance.prov.model.QualifiedName;
import org.openprovenance.prov.template.log2prov.interfaces.*;
import org.openprovenance.prov.template.types.TypesRecordProcessor;
import tools.jackson.core.JacksonException;

abstract public class FileBuilder {
    static ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();

    static Logger logger= LogManager.getLogger(FileBuilder.class);


    public static void reader(InputStream is, DocumentProcessor dp) {
        //BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        try {
            reader(is, dp, null);
        } catch (IOException e) {
            e.printStackTrace();
            throw new RuntimeException("io problem", e);
        }
    }

    public static ProxyManagement pm=new ProxyManagement();

    public static void reader(InputStream r, DocumentProcessor dp, RecordProcessor rp) throws IOException {
        reader(r,dp,rp,null);
    }
    public static Map<String, Object> reader(InputStream r, DocumentProcessor dp, RecordProcessor rp, TypesRecordProcessor tp) throws IOException {

        CSVParser parser = composites.isEmpty() ? CSVParser.parse(r, StandardCharsets.UTF_8, CSVFormat.DEFAULT)
                : CSVParser.parse(separateElements(new String(r.readAllBytes(), StandardCharsets.UTF_8)), CSVFormat.DEFAULT);
        List<CSVRecord> records=parser.getRecords();

        Map<String, String> sqlInsert=new HashMap<>();

        final Map<QualifiedName, Set<String>> knownTypeMap = new HashMap<>();
        final Map<QualifiedName, Set<String>> unknownTypeMap = new HashMap<>();
        final Map<QualifiedName, Map<String,Collection<String>>> idata = new HashMap<>();

        processRecords(records, dp, rp, tp, sqlInsert, knownTypeMap, unknownTypeMap, idata);
        if (dp!=null) dp.end();
        if (rp!=null) rp.end();
        if (tp!=null) {
            final int bound = tp.getLevelNumber();
            tp.computeLevels(registry, clientRegistry, pm, knownTypeMap, unknownTypeMap, idata, bound);
            Map<String, Collection<Integer>> types=tp.computeTypesPerNode(bound);
            tp.computeFeatureVector(types);
            return tp.getResult();
        }
        return null;
    }

    public static void processRecords(List<CSVRecord> records, DocumentProcessor dp, RecordProcessor rp, TypesRecordProcessor tp, Map<String, String> sqlInsert, Map<QualifiedName, Set<String>> knownTypeMap, Map<QualifiedName, Set<String>> unknownTypeMap, Map<QualifiedName, Map<String, Collection<String>>> idata) {
        for (CSVRecord record: records) {
            int size=record.size();
            Object[] args=new Object[size];
            String methodName=null;
            for (int i=0; i<size; i++ ) {
                String s = record.get(i);
                if (i==0) {
                    methodName=s;
                }
                if (s==null || s.isEmpty()) {
                    args[i] = null;
                } else {
                    args[i] = s;
                }
            }
            processRecord(methodName, args, dp, rp, tp, sqlInsert, knownTypeMap, unknownTypeMap, idata);
        }
    }

    public static void processRecord(String methodName, Object[] args, DocumentProcessor dp, RecordProcessor rp, TypesRecordProcessor tp, Map<String, String> sqlInsert, Map<QualifiedName, Set<String>> knownTypeMap, Map<QualifiedName, Set<String>> unknownTypeMap, Map<QualifiedName, Map<String, Collection<String>>> idata) {
        FileBuilder builder=(methodName==null)? null: registry.get(methodName);
        if (builder==null && composites.containsKey(methodName)) {
            logger.debug("header of a composite record " + methodName); // its elements have their own records
        } else if (builder==null) {
            // T32: skip the records we don't understand; looked up before any proxy is made of the client builder,
            // which there isn't for an unknown record
            logger.warn("unknown record " + methodName + ": skipped (known: " + new TreeSet<>(registry.keySet()) + ")");
        } else {
            if (dp !=null) dp.process(builder.make(args));
            if (rp !=null) {
                ProxySQLInterface clientBuilder=pm.facadeProxy(ProxySQLInterface.class,clientRegistry.get(methodName));
                processRecordForSql(rp, sqlInsert, args, methodName, clientBuilder);
            }
            if (tp !=null) {

                ProxyMakerInterface makerBuilder=pm.facadeProxy(ProxyMakerInterface.class,builder);
                Map<String, Map<String, BiFunction<Object, String, Collection<String>>>> propertyConverters= tp.getPropertyConverters();
                Map<String, Map<String, TriFunction<Object, String, String, Collection<Pair<String, Collection<String>>>>>> idataConverters= tp.getIDataConverters();
                Object typeManager=makerBuilder.getTypeManager(knownTypeMap, unknownTypeMap,propertyConverters, idata,idataConverters);

                makerBuilder.make(args,typeManager);

                tp.process(methodName, args);
            }
        }
    }


    private static void processRecordForSql(RecordProcessor rp, Map<String, String> sqlInsert, Object[] args, String methodName, ProxySQLInterface clientBuilder) {
        Object bean2sqlFun= clientBuilder.bean2sql();
        String finalMethodName = methodName;
        String insert= sqlInsert.computeIfAbsent(methodName, (s -> {
            String tmp= clientBuilder.getSQLInsert();
            rp.insertHead(finalMethodName,tmp);
            return tmp;
        }));
        Object bean= clientBuilder.toBean(args);
        ProxyBeanInterface proxyBean=pm.facadeProxy(ProxyBeanInterface.class,bean);
        rp.process(methodName, (String)proxyBean.process(bean2sqlFun));
    }

    public static void Oldreader(BufferedReader r, DocumentProcessor dp) {
        String line;
        try {
            line = r.readLine();
            while(line!=null) {
                try {
                   // System.out.println(line);
                    Object[] objects = mapper.readValue(line, Object[].class);
                    String methodName=(String)objects[0];
                    FileBuilder builder=registry.get(methodName);
                    if (builder!=null) {
                        dp.process(builder.make(objects));
                        
                    } else {
                        System.out.println("unknown method " + methodName);
                    }
                } catch (JacksonException e) {
                    e.printStackTrace();
                }
                line= r.readLine();
            }
        } catch (JacksonException | IOException e1) {
            e1.printStackTrace();
        }


    }
    
    public abstract Document make(Object[] objects);

    public static final HashMap<String,FileBuilder> registry= new HashMap<>();
    public static final HashMap<String,Object> clientRegistry= new HashMap<>();



    /** The composite templates, by the keys that their header records may carry, and the template of their elements (T26). */
    private static final Map<String,String> composites= new HashMap<>();

    /**
     * Declares a composite template. Its log is a header record, which says nothing in PROV, and a record for each of its
     * elements, of the template that it consists of: the provenance of a composite is that of its elements.
     */
    public static boolean registerComposite(String fullyQualifiedName, String name, String consistsOf) {
        composites.put(fullyQualifiedName, consistsOf);
        composites.putIfAbsent(name, consistsOf);
        return true;
    }

    /** The clients generated before 2.6.1 wrote a backslash and an n, and no line break, before each element of a composite. */
    static String separateElements(String log) {
        for (String element: new HashSet<>(composites.values())) {
            FileBuilder builder=registry.get(element);
            for (String key: (builder==null)? List.of(element): builder.keys()) {
                log=log.replace("\\n"+key+",", "\n"+key+",");
            }
        }
        return log;
    }

    /**
     * Registers a builder under the keys a record may carry in its first column (T32): the template's fully qualified
     * name, which the generated client writes, and its short name, which logs written before the client wrote the fully
     * qualified name carry. A short name that is also another template's key is left to that template.
     * @param builder a log2prov builder
     */
    public static void register(FileBuilder builder) {
        Object clientBuilder=pm.facadeProxy(ProxyClientAccessorInterface.class,builder).getClientBuilder();
        for (String key: builder.keys()) {
            FileBuilder previous=registry.get(key);
            if (previous!=null && previous!=builder && !previous.getClass().equals(builder.getClass())) {
                if (key.equals(builder.getFullyQualifiedName())) {
                    logger.warn("record key " + key + " of " + builder.getClass().getName() + " replaces " + previous.getClass().getName());
                } else {
                    logger.warn("record key " + key + " of " + builder.getClass().getName() + " already taken by " + previous.getClass().getName() + ": not registered");
                    continue;
                }
            }
            registry.put(key,builder);
            clientRegistry.put(key,clientBuilder);
        }
    }

    /**
     * The keys under which this builder is registered: its fully qualified name, then its short name.
     * @return a list of one or two distinct keys
     */
    public List<String> keys() {
        List<String> keys=new LinkedList<>();
        String fqn=getFullyQualifiedName();
        if (fqn!=null) keys.add(fqn);
        String name=getName();
        if (name!=null && !keys.contains(name)) keys.add(name);
        return keys;
    }

    abstract public String getName();
    abstract public String getFullyQualifiedName();

    public static boolean registerBuilders(String[] builders, org.openprovenance.prov.model.ProvFactory pf) {
        boolean ok=true;
        for (String builder: builders) {
            if (builder==null) {
                // the Init generated before 2.6.1 has an empty slot for each composite, which has no builder (T26)
                logger.warn("no log2prov builder in a slot of the catalogue's builders (a composite template?): skipped");
                continue;
            }
            Class<?> cl;
            try {
                cl = Class.forName(builder);
                cl.getDeclaredConstructor(org.openprovenance.prov.model.ProvFactory.class).newInstance(pf);
            } catch (ClassNotFoundException | InstantiationException | IllegalAccessException | IllegalArgumentException | InvocationTargetException | NoSuchMethodException | SecurityException e) {
                ok=false;
                e.printStackTrace();
            }

        }
        return ok;
    }

    public Integer toInt(Object v) {
        if (v==null) return null; //0
        if (v instanceof Integer) return (Integer)v;
        return Integer.valueOf(v.toString());
    }
    public Long toLong(Object v) {
        if (v==null) return null; //0L
        if (v instanceof Long) return (Long)v;
        return Long.valueOf(v.toString());
    }
    public Float toFloat(Object v) {
        if (v==null) return null; // 0.0f;
        if (v instanceof Float) return (Float) v;
        return Float.valueOf(v.toString());
    }
    public Double toDouble(Object v) {
        if (v==null) return null; //0.0;
        if (v instanceof Double) return (Double) v;
        return Double.valueOf(v.toString());
    }
    public Boolean toBoolean(Object v) {
        if (v==null) return null; //false;
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.valueOf(v.toString());
    }
    public void register(Map<String, FileBuilder> m) {
        for (String key: keys()) m.put(key,this);
    }

    private Map<String,String> variableMap=new HashMap<>();

    public void setVariableMap(Map<String,String> m) {
        this.variableMap=m;
    }
    public Map<String,String> getVariableMap() {
        return variableMap;
    }


}
