#!/usr/bin/env python3
"""pages.py <site> <forms.html of ProvToolbox's archetype> <name=value>...

Makes in <site>, beside webjars/: forms.html, ProvToolbox's page with this deployment's values, and what it loads beside it. The
server delivers the folder under its context. `make pages` calls it.
"""
import glob, json, os, re, shutil, sys

# what the page asks of the Java service and the Rust server does not answer: said on the tab, and not offered
ABSENT = {"#tab_navigator": "The walk through the records", "#tab_slicer": "The paths between two records",
          "#tab_activity": "The counts of use", "#tab_instantiate": "The expansion of a template given by its address"}
# the controls of the Composer that it refuses: it records JSON, and answers in JSON, only
REFUSED = {"button-submit-csv": "A submission in CSV", "toggle-accept-format": "An answer in CSV"}


def one(folder, pattern):
    found = glob.glob(os.path.join(folder, "webjars", pattern))
    if len(found) != 1:
        sys.exit("pages: %d folders webjars/%s, one expected" % (len(found), pattern))
    return os.path.basename(found[0])


def check(file):
    """The catalogue's JavaScript asks for no module that its bundle lacks: that stops the build, not the page."""
    text = open(file, encoding="utf-8").read()
    missing = sorted(set(re.findall(r"require\('([^']+)'\)", text)) - set(re.findall(r"pastDefine\('([^']+)'", text)))
    if missing:
        sys.exit("pages: past-bundle.js asks for modules that it lacks (was the catalogue compiled by an earlier ProvToolbox?): " + ", ".join(missing))


def generated(source):
    """A file of ProvToolbox's archetype, a template of Velocity, as the archetype would write it."""
    text = re.sub(r"(?m)^#set\(.*\)\n", "", open(source, encoding="utf-8").read())
    for name, sign in (("dollar", "$"), ("pound", "#"), ("escape", "\\")):
        text = text.replace("${symbol_%s}" % name, sign)
    return text


def page(site, source, values):
    text = generated(source)
    # then its values, as the war's build fills them in
    v = {"webjars.%s.version" % name: one(site, folder + "/*") for name, folder in (
        ("bootstrap", "bootstrap"), ("fontawesome", "font-awesome"), ("swagger-ui", "swagger-ui"), ("jquery", "jquery"),
        ("underscore", "underscore"), ("jquery.csv", "jquery-csv"), ("plotlyjs", "plotly.js"))}
    v["webjars.datatables.version"] = "none"   # only in a comment of the page
    v.update(values)
    library = v["the.template.library"]
    v["pom.the.template.library.version"] = one(site, library + "/*")
    base = "%s/webjars/%s/%s" % (v["service.context"], library, v["pom.the.template.library.version"])
    v["templates.url.prefix"] = v["image.url.prefix"] = base + "/templates/"
    v["cbindings.url.prefix"] = base + "/cbindings/"
    for name, value in v.items():
        text = text.replace("${%s}" % name, value)
    left = sorted(set(re.findall(r"\$\{[a-z][a-zA-Z.-]*\.[a-zA-Z.-]+\}", text)))
    if left:
        sys.exit("pages: forms.html has values that this archetype does not know: " + ", ".join(left))
    if not os.path.exists(os.path.join(site, "webjars", library, v["pom.the.template.library.version"], "js", "past-bundle.js")):
        sys.exit("pages: the template library has no js/past-bundle.js: its catalogue was compiled without javascript_dir")
    check(os.path.join(site, "webjars", library, v["pom.the.template.library.version"], "js", "past-bundle.js"))
    said = """<script>
/* added by pages.py: the tabs and the controls whose requests the Rust store does not answer */
Object.entries(%s).forEach(function (e) {
    var tab = document.querySelector('a.nav-link[href="' + e[0] + '"]');
    if (!tab) return;
    tab.classList.add('disabled');
    tab.setAttribute('aria-disabled', 'true');
    tab.parentElement.title = e[1] + ' is not served by the Rust store.';
});
Object.entries(%s).forEach(function (e) {
    var control = document.getElementById(e[0]);
    if (!control) return;
    control.disabled = true;
    control.title = control.parentElement.title = e[1] + ' is not served by the Rust store.';
});
</script>
""" % (json.dumps(ABSENT), json.dumps(REFUSED))
    beside = os.path.dirname(source)
    open(os.path.join(site, "provservice.js"), "w", encoding="utf-8").write(generated(os.path.join(beside, "provservice.js")))
    shutil.copy(os.path.join(beside, "favicon.ico"), site)
    # the folder's own address, <context>/, leads to the page
    open(os.path.join(site, "index.html"), "w", encoding="utf-8").write('<!DOCTYPE html>\n<meta charset="utf-8"><meta http-equiv="refresh" content="0; url=forms.html"><title>forms.html</title>\n<a href="forms.html">forms.html</a>\n')
    at = text.rindex("</body>")
    open(os.path.join(site, "forms.html"), "w", encoding="utf-8").write(text[:at] + said + text[at:])


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    page(sys.argv[1], sys.argv[2], dict(a.split("=", 1) for a in sys.argv[3:]))
    print("pages: forms.html")
