package org.openprovenance.prov.template.compiler.past.annotations;

import org.openprovenance.prov.template.compiler.past.Expression;

/**
 * On a constructor: the value that JavaScript gives to one of its last parameters when it is absent (T53). A JavaScript
 * class has one {@code constructor}: this one then stands for the constructors that have only its first parameters, which
 * are not written. See {@link DefaultArgumentPython}, for Python.
 */
public class DefaultArgumentJavascript extends JsAnnotation {
    public static final String NAME = "js:@DefaultArgument";
    private final String parameter;
    private final Expression value;

    public DefaultArgumentJavascript(String parameter, Expression value) {
        super(NAME);
        this.parameter = parameter;
        this.value = value;
    }

    public String getParameter() {
        return parameter;
    }

    public Expression getValue() {
        return value;
    }
}
