import java.util.*;
import org.example.t50.catalogue.client.logger.Logger;
import org.example.t50.checking.client.common.*;
import org.example.t50.making.client.common.*;
import org.openprovenance.prov.client.Builder;

/**
 * T53: what the page of the archetype (forms.html, form2.html and TemplateManager.js) does with the generated classes, in
 * Java; page.js does the same in JavaScript, and both must print the same.
 */
public class PageMain {
  static String text(Object o) {
    if (o instanceof Object[]) {
      List<String> l = new ArrayList<>();
      for (Object e : (Object[]) o) l.add(text(e));
      return "[" + String.join(", ", l) + "]";
    }
    return String.valueOf(o);
  }

  static Object call(Object o, String m) {
    try {
      return o.getClass().getMethod(m).invoke(o);
    } catch (NoSuchMethodException e) {
      return "absent";
    } catch (java.lang.reflect.InvocationTargetException e) {
      if (e.getCause() instanceof UnsupportedOperationException) return "unsupported";
      throw new RuntimeException(e);
    } catch (ReflectiveOperationException e) {
      throw new RuntimeException(e);
    }
  }

  static String kind(Object o) {
    return o == null ? "null" : o instanceof Number ? "number" : o instanceof String ? "text" : "other";
  }

  public static void main(String[] args) {
    // the menus of Composer, Navigator and Slicer
    Builder[] builders = new Logger().getBuilders();
    for (Builder b : builders) {
      System.out.println("builder " + b.getName() + " " + b.getFullyQualifiedName() + " " + b.getTemplateName() + " " + call(b, "getCBindings")
              + " " + call(b, "getBaseRelations") + " " + call(b, "isCompositeOf"));
      System.out.println("  order " + text(b.getPropertyOrder()) + " inputs " + text(call(b, "getInputs")) + " outputs " + text(call(b, "getOutputs"))
              + " compulsory " + text(call(b, "getCompulsoryInputs")) + " foreign " + text(call(b, "getForeign")));
    }
    MakingBuilder making = (MakingBuilder) builders[0];
    CheckingBuilder checking = (CheckingBuilder) builders[1];
    Making_compositeBuilder composite = (Making_compositeBuilder) builders[2];

    // Composer: a bean filled from the form, and its CSV
    MakingBean bean = making.newBean();
    bean.plot = "p,1"; bean.curve = "it's"; bean.config = null; bean.making = "m"; bean.made = 12;
    System.out.println("csv " + bean.process(making.aArgs2CsVConverter));
    System.out.println("sql " + making.getSQLInsert() + " " + making.getSQLInsertStatement() + " " + bean.process(making.aBean2SqlConverter));

    // the answer of the service, a CSV record of texts: the bean made from it
    Object[] record = { "t50.Making", "p", "c", "f", "m", "12", "13", null };
    MakingBean rebuilt = making.record2bean(record);
    System.out.println("bean " + rebuilt.isA + " " + rebuilt.plot + " " + rebuilt.made + " " + kind(rebuilt.made) + " " + rebuilt.used_curve + " " + rebuilt.used_config);
    System.out.println("csv again " + making.aRecord2CsvConverter.apply(record));
    System.out.println("to bean " + making.toBean(record).used_curve + " " + making.aRecord2BeanConverter.apply(record).made);
    CheckingBean checked = checking.record2bean(new Object[] { "t50.Checking", "p", "k", "3", "r9", "8" });
    System.out.println("checking " + checked.copies + " " + kind(checked.copies) + " " + checked.report + " " + kind(checked.report) + " " + checked.used_plot);

    // the Logger's own methods
    System.out.println("log " + Logger.logMaking("p", "c", "f", "m", 1, 2, 3));
    System.out.println("log " + Logger.logChecking("p", "k", 2, "r", 5));
    System.out.println("bean " + Logger.beanChecking("p", "k", 2, "r", 5).copies + " " + Logger.beanMaking("p", "c", "f", "m", 1, 2, 3).used_config);

    // a composite: its CSV, from a bean with two elements, and the bean made from the records of the service
    Making_compositeBean cbean = composite.newBean();
    cbean.type = "t50.Making";
    cbean.count = 2;
    for (String p : List.of("p1", "p2")) {
      MakingBean e = making.newBean();
      e.plot = p; e.curve = "c"; e.config = "f"; e.making = "m";
      cbean.addElements(e);
    }
    System.out.println("composite csv " + cbean.process(composite.aArgs2CsVConverter));
    List<Object[]> records = new ArrayList<>();
    records.add(new Object[] { "t50.MakingComposite", null, "2", "t50.Making" });
    records.add(new Object[] { "t50.Making", "p1", "c", "f", "m", "21", "22", "23" });
    records.add(new Object[] { "t50.Making", "p2", "c", "f", "m", "31", "32", "33" });
    Making_compositeBean back = composite.aRecord2BeanConverter.apply(records);
    System.out.println("composite " + back.isA + " " + back.count + " " + kind(back.count) + " " + back.type + " " + back.__elements.size());
    for (MakingBean e : back.__elements) System.out.println("  element " + e.plot + " " + e.made + " " + kind(e.made) + " " + e.used_config);
  }
}
