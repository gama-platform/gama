# Headless launcher JAR

A **headless launcher JAR** is a distribution option. It is not an executable cache, and it is independent of the optional GAML bytecode compiler. For a trusted project already packaged as `.gamp`, use a matching installation:

```sh
gama-headless.sh -package-launcher project.gamp model.jar
java -jar model.jar /absolute/path/to/gama-headless.sh new-run-directory -until-cycle 100
```

The Java 25 launcher above is for Unix/macOS. On Windows, use `gama-headless.bat -run-launcher-package model.jar -until-cycle 100`. GAMA compiles the packaged source on launch. Include model data, resolve project links and install the required plugins in the host; external GAML paths are not rewritten. Export rejects embedded plugins, unresolved links, dependency warnings and `.gamp` files larger than 64 MiB. Only execute trusted JARs and trusted models.
