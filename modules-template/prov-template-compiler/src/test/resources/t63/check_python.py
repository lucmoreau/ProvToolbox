"""T63: every module of a generated catalogue can be imported, and none uses a name that is defined nowhere.

usage: check_python.py <generated python> <runtime>; prints what is wrong, and nothing if all is well."""
import ast
import builtins
import importlib
import os
import symtable
import sys


def undefined(source, path):
    """The names read as global ones that the module does not define, and Python does not have."""
    top = symtable.symtable(source, path, 'exec')
    defined = {s.get_name() for s in top.get_symbols() if s.is_assigned() or s.is_imported() or s.is_namespace()}

    def walk(table):
        for s in table.get_symbols():
            name = s.get_name()
            if s.is_referenced() and (s.is_global() or table is top) and name not in defined and not hasattr(builtins, name):
                yield name + ' in ' + table.get_name()
        for child in table.get_children():
            yield from walk(child)

    return set(walk(top))


def missing_attributes(source):
    """The static methods of Java called on Python's own types, such as int.valueOf."""
    types = ('int', 'float', 'str', 'bool', 'object')
    return {n.value.id + '.' + n.attr for n in ast.walk(ast.parse(source))
            if isinstance(n, ast.Attribute) and isinstance(n.value, ast.Name) and n.value.id in types
            and not hasattr(getattr(builtins, n.value.id), n.attr)}


def main(root, runtime):
    sys.path[:0] = [root, runtime]
    count = 0
    for directory, _, files in os.walk(root):
        for file in sorted(files):
            if not file.endswith('.py'):
                continue
            count += 1
            path = os.path.join(directory, file)
            module = os.path.relpath(path, root)[:-3].replace(os.sep, '.')
            try:
                with open(path) as f:
                    source = f.read()
                for problem in sorted(undefined(source, path) | missing_attributes(source)):
                    print(module + ': ' + problem)
                importlib.import_module(module)
            except Exception as e:
                print(module + ': ' + type(e).__name__ + ': ' + str(e))
    if count == 0:
        print('no module in ' + root)


main(sys.argv[1], sys.argv[2])
