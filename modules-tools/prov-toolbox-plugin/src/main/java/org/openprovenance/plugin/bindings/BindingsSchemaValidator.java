package org.openprovenance.plugin.bindings;

import org.apache.commons.io.IOUtils;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.openprovenance.prov.template.core.Bindings;
import org.openprovenance.prov.template.core.Instantiater;


import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

@Mojo(name = "validate-bindings", defaultPhase = LifecyclePhase.INTEGRATION_TEST)
public class BindingsSchemaValidator extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(property = "validate-bindings.warning", defaultValue = "false")
    private boolean warning;


    @Parameter(property = "validate-bindings.args")
    private List<String> args = new ArrayList<>();

    public void execute() throws MojoExecutionException {
        try {
            List<String> classpathElements = project.getCompileClasspathElements();
            URL[] urls = new URL[classpathElements.size()];
            for (int i = 0; i < classpathElements.size(); i++) {
                urls[i] = new URL("file://" + classpathElements.get(i));
            }
            //System.out.println("urls=" + urls);
            //System.out.println("args=" + args);

            // copy file f to a temporary file with name openprovenance-bindings-schema-${project.version}.json
            String projectVersion = project.getVersion(); // get the project version
            String tempFileName = "openprovenance-bindings-schema-" + projectVersion + ".json"; // create the temp file name

            // create a path for the temp file in the system's default temporary-file directory
            Path tempFilePath = Paths.get(System.getProperty("java.io.tmpdir"), tempFileName);

            IOUtils.copy(Instantiater.class.getClassLoader().getResourceAsStream("jsonschema/bindings-schema.json"), Files.newOutputStream(tempFilePath));

            for (String arg : args) {

                // call command line executable ajv with argument f.getAbsolutePath()
                ProcessBuilder pb = new ProcessBuilder("ajv", "validate", "-s", tempFilePath.toString(), "-d", asJson(arg).toString());
                pb.inheritIO();
                Process p = pb.start();
                int exitCode = p.waitFor();
                if (exitCode != 0) {
                    if (warning) {
                        getLog().warn("Failed to validate " + arg);
                    } else {
                        throw new MojoExecutionException("Failed to validate " + arg);
                    }
                }


            }
        } catch (Exception e) {
            throw new MojoExecutionException("Failed to execute class ", e);
        }
    }

    /** The file to validate: ajv reads JSON only, so bindings in yaml are converted to a temporary file (T21). */
    static Path asJson(String file) throws IOException {
        if (!Bindings.YAML.equals(Bindings.formatOf(file))) return Path.of(file);
        Path json = Files.createTempFile(Path.of(file).getFileName().toString() + "-", ".json");
        json.toFile().deleteOnExit();
        try (InputStream is = Files.newInputStream(Path.of(file))) {
            Files.writeString(json, Bindings.yamlToJson(is));
        }
        return json;
    }
}
