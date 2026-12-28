package org.openprovenance.prov.template.compiler.past.annotations;

import org.openprovenance.prov.template.compiler.past.Expression;

/**
 * On a constructor: the value that Python gives to one of its last parameters when it is absent. Python has one
 * {@code __init__} for a class: this one then stands for the constructors that have only its first parameters, which are
 * not written.
 */
public class DefaultArgumentPython extends PythonAnnotation {

    public static final String NAME = "python:@DefaultArgument";
    private final String parameter;
    private final Expression value;

    public DefaultArgumentPython(String parameter, Expression value) {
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
