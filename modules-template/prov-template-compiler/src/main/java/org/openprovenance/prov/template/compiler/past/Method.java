package org.openprovenance.prov.template.compiler.past;
import org.openprovenance.prov.template.compiler.past.annotations.PastAnnotation;
import org.openprovenance.prov.template.compiler.past.type.TypeName;

import javax.lang.model.element.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.openprovenance.prov.template.compiler.CompilerUtil.previousMethodAndLine;
import static org.openprovenance.prov.template.compiler.past.annotations.AnnotationConverter.toAnnotation;

public class Method {
    public List<Comment> comments=new java.util.ArrayList<>();
    public String name;
    public TypeName returnType;
    public List<Parameter> parameters=new java.util.ArrayList<>();
    public List<Statement> body=new java.util.ArrayList<>();
    public List<Modifier> modifiers=new java.util.ArrayList<>();
    public List<TypeName> typeVariables=new java.util.ArrayList<>();
    public List<PastAnnotation> annotation=new java.util.ArrayList<>();
    public List<TypeName> exceptions=new java.util.ArrayList<>();

    public Method() {}
    public Method(String name, TypeName returnType, List<Parameter> parameters, List<Statement> body, Collection<Modifier> modifiers, List<Comment> comments) {
        this.name = name;
        this.returnType = returnType;
        this.parameters.addAll(parameters);
        this.body.addAll(body);
        this.modifiers.addAll(modifiers);
        this.comments.addAll(comments);
    }
    public Method(String name) {
        this.name = name;
    }


    @Override
    public String toString() {
        return "Method{" +
                "name='" + name + '\'' +
                ", returnType='" + returnType + '\'' +
                ", parameters=" + parameters +
                ", body=" + body +
                '}';
    }

    public boolean isStatic() {
        return modifiers.contains(Modifier.STATIC);
    }

    public Method MODIFIERS(Modifier... modifiers) {
        this.modifiers.addAll(Arrays.asList(modifiers));
        return this;
    }

    public Method RETURNS(TypeName typeT) {
        this.returnType=typeT;
        return this;
    }

    public Method addTypeVariables(TypeName... typeVars) {
        this.typeVariables.addAll(Arrays.asList(typeVars));
        return this;
    }

    public Method PARAMETERS(Parameter... parameters) {
        for (Parameter parameter: parameters) {
            if (parameter == null) throw new IllegalArgumentException("null parameter");
            this.parameters.add(parameter);
        }
        return this;
    }
    public Method PARAMETERS(List<Parameter> parameters) {
        for (Parameter parameter: parameters) {
            if (parameter == null) throw new IllegalArgumentException("null parameter");
            this.parameters.add(parameter);
        }
        return this;
    }

    public Method PARAMETER(TypeName typeName, String parameterName) {
        this.parameters.add(new Parameter(parameterName, typeName));
        return this;
    }


    public Method THROWS(TypeName exceptionTypeName) {
        this.exceptions.add(exceptionTypeName);
        return this;
    }

    public Method addStatement(Statement statement) {
        this.body.add(statement);
        return this;
    }
    public Method BODY(Statement... statements) {
        for (Statement statement: statements) {
            if (statement == null) throw new IllegalArgumentException("null statement");
            this.body.add(statement);
        }
        return this;
    }

    public Method COMMENT(String format, Object... args) {
        this.comments.add(new Comment(format, args));
        return this;
    }

    public Method COMMENT(boolean internal, String format, Object... args) {
        if (internal) {
            this.addStatement(new Comment(format, args));
        } else {
            this.comments.add(new Comment(format, args));
        }
        return this;
    }

    public static Method METHOD(String name) {
        return new Method(name);
    }

    public Method ANNOTATION(org.openprovenance.prov.template.compiler.past.annotations.PastAnnotation... annot) {
        for (org.openprovenance.prov.template.compiler.past.annotations.PastAnnotation a: annot) {
            if (a==null) {
                throw new IllegalArgumentException("Annotation cannot be null");
            }
            this.annotation.add(a);
        }
        return this;
    }

    public Method ANNOTATIONS(String... annot) {
        for (String a: annot) {
            if (a==null) {
                throw new IllegalArgumentException("Annotation cannot be null");
            }
            this.annotation.add(toAnnotation(a));
        }
        return this;
    }

    public Method COMMENTS(Comment... comments) {
        for (Comment comment: comments) {
            if (comment == null) throw new IllegalArgumentException("null comment");
            this.comments.add(comment);
        }
        return this;
    }

    public Method commentFileLocation() {
        StackTraceElement stackTraceElement = previousMethodAndLine();
        COMMENT(true, "PAST generator method. Created by class $L, method $L",
                stackTraceElement.getClassName(), stackTraceElement.getMethodName());
        COMMENT(true, "in file $L, at line $L",
                stackTraceElement.getFileName(), stackTraceElement.getLineNumber());
        return this;
    }
}
