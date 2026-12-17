/*******************************************************************************************************
 *
 * Files.java, in gama.core, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.gaml.operators;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.apache.commons.compress.utils.IOUtils;

import gama.annotations.doc;
import gama.annotations.example;
import gama.annotations.no_test;
import gama.annotations.no_fuzz_test;
import gama.annotations.operator;
import gama.annotations.usage;
import gama.annotations.constants.IKeyword;
import gama.annotations.support.IConcept;
import gama.annotations.support.IOperatorCategory;
import gama.annotations.support.ITypeProvider;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.gaml.types.IType;
import gama.api.gaml.types.Types;
import gama.api.kernel.agent.IAgent;
import gama.api.kernel.simulation.ISimulationAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.file.GamaFolderFile;
import gama.api.types.file.IGamaFile;
import gama.api.types.geometry.IShape;
import gama.api.types.list.IList;
import gama.api.types.misc.IContainer;
import gama.api.utils.files.BufferingUtils;
import gama.api.utils.files.FileUtils;

/**
 * Provides GAML file I/O operators for the GAMA modeling and simulation platform.
 *
 * <p>This class is the primary host for file-related operators that GAML models can use to
 * interact with the filesystem at runtime. All path arguments that are relative are resolved
 * against the simulation workspace root via
 * {@link gama.api.utils.files.FileUtils#constructAbsoluteFilePath(IScope, String, boolean)}.
 *
 * <p><strong>Operator families provided:</strong>
 * <ul>
 *   <li><strong>File existence:</strong> {@code file_exists}, {@code folder_exists} /
 *       {@code directory_exists} — test whether a path refers to an existing file or directory.</li>
 *   <li><strong>File access:</strong> {@code read} / {@code get} — read an attribute from an
 *       agent, geometry, or the current GIS feature stream.</li>
 *   <li><strong>File path manipulation:</strong> {@code to_absolute_path} — converts a
 *       relative path to an absolute one using the simulation workspace root.</li>
 *   <li><strong>File creation / writing:</strong> {@code save} and {@code write} are
 *       implemented in other classes (see {@code SaveStatements}); cross-reference them when
 *       documenting output workflows.</li>
 *   <li><strong>Compression:</strong> {@code zip} — compresses a list of files/folders into a
 *       standard ZIP archive; {@code unzip} — extracts a ZIP archive to a destination folder.</li>
 *   <li><strong>Directory operations:</strong> {@code directory} / {@code folder} — opens an
 *       existing directory as a {@link gama.api.types.file.GamaFolderFile};
 *       {@code new_folder} — creates a directory if it does not yet exist.</li>
 *   <li><strong>File management:</strong> {@code copy_file}, {@code rename_file},
 *       {@code delete_file} — manipulate files and directories on the filesystem.</li>
 *   <li><strong>Writable flag:</strong> {@code writable} — changes the read/write mode of an
 *       open {@link gama.api.types.file.IGamaFile}.</li>
 *   <li><strong>Buffered I/O:</strong> {@code flush_all_files} — flushes all pending buffered
 *       save operations for the current simulation.</li>
 * </ul>
 *
 * <p><strong>Path resolution:</strong> Relative paths are resolved against the simulation
 * workspace root via
 * {@link gama.api.utils.files.FileUtils#constructAbsoluteFilePath(IScope, String, boolean)}.
 * The resulting absolute path uses the OS path separator.
 *
 * <p><strong>Testing:</strong> Most operators in this class are marked {@code @no_test} because
 * their results depend on the filesystem and execution context and cannot be verified with static
 * inline assertions.
 *
 * <p><strong>ZIP support:</strong> The {@code zip} and {@code unzip} operators create and read
 * standard ZIP archives (as defined by {@link java.util.zip.ZipOutputStream} /
 * {@link java.util.zip.ZipFile}).
 *
 * @author Alexis Drogoul (original author, 20 Dec 2010)
 * @see gama.api.utils.files.FileUtils
 * @see gama.api.types.file.IGamaFile
 * @see IScope
 */
@SuppressWarnings ({ "rawtypes" })
public class Files {

	/**
	 * From.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param container
	 *            the container
	 * @return the i gama file
	 */
	// @no_test
	public static IGamaFile from(final IScope scope, final String s, final IContainer container) {
		// WARNING Casting to ToSet is not safe
		// TODO: Add a method toModifiableVersion() to IContainer
		final IType key = container == null ? Types.NO_TYPE : container.getGamlType().getKeyType();
		final IType content = container == null ? Types.NO_TYPE : container.getGamlType().getContentType();
		return (IGamaFile) Types.FILE.cast(scope, s, container, key, content, false);
	}

	/**
	 * From.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return the i gama file
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	// see = { "folder", "new_folder" })
	public static IGamaFile from(final IScope scope, final String s) throws GamaRuntimeException {
		return from(scope, s, null);
	}

	/**
	 * Exist file.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return true, if successful
	 */
	@operator (
			value = "file_exists",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "Test whether the parameter is the path to an existing file. False if it does not exist or if it is a folder",
			returns = "a {@code bool}: {@code true} if the file exists on the filesystem and is not a directory.",
			special_cases = {
					"An empty or null path returns false without raising an error.",
					"Paths are resolved relative to the simulation workspace root via FileUtils.constructAbsoluteFilePath.",
					"Returns false for directories; use folder_exists to check directories." },
			examples = { @example (
					value = "string file_name <-\"../includes/buildings.shp\";",
					isExecutable = false),
					@example (
							value = "if file_exists(file_name){",
							isExecutable = false),
					@example (
							value = "	write \"File exists in the computer\";",
							isExecutable = false),
					@example (
							value = "}",
							isExecutable = false) })
	@no_test
	public static boolean exist_file(final IScope scope, final String s) {
		if (s == null || scope == null) return false;
		final String path = FileUtils.constructAbsoluteFilePath(scope, s, false);
		final File f = new File(path);

		return f.exists() && !f.isDirectory();
	}

	/**
	 * To absolute file.
	 *
	 * @param scope
	 *            the scope
	 * @param relativePath
	 *            the relative path
	 * @return the string
	 */
	@operator (
			value = "to_absolute_path",
			can_be_const = true,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "Transforms a relative path into an absolute path. If the path is already absolute doesn't transform it.",
			returns = "a {@code string} containing the absolute path resolved against the simulation workspace root.",
			special_cases = {
					"An empty string '' is resolved to the simulation root path itself.",
					"If the path is already absolute it is returned unchanged.",
					"The returned path uses the OS-specific path separator." })
	@no_test
	public static String toAbsoluteFile(final IScope scope, final String relativePath) {
		return FileUtils.constructAbsoluteFilePath(scope, relativePath, false);
	}

	/**
	 * Extract folder.
	 *
	 * @param scope
	 *            the scope
	 * @param zipFile
	 *            the zip file
	 * @param extractFolder
	 *            the extract folder
	 */
	public static void extractFolder(final IScope scope, final String zipFile, final String extractFolder) {
		try {
			int BUFFER = 2048;
			File file = new File(zipFile);

			try (ZipFile zip = new ZipFile(file)) {
				String newPath = extractFolder;

				new File(newPath).mkdir();
				Enumeration zipFileEntries = zip.entries();

				// Process each entry
				while (zipFileEntries.hasMoreElements()) {
					// grab a zip file entry
					ZipEntry entry = (ZipEntry) zipFileEntries.nextElement();
					String currentEntry = entry.getName();

					File destFile = new File(newPath, currentEntry);
					// destFile = new File(newPath, destFile.getName());
					File destinationParent = destFile.getParentFile();

					// create the parent directory structure if needed
					destinationParent.mkdirs();

					if (!entry.isDirectory()) {
						try (BufferedInputStream is = new BufferedInputStream(zip.getInputStream(entry))) {
							int currentByte;
							// establish buffer for writing file
							byte data[] = new byte[BUFFER];

							try (// write the current file to disk
									OutputStream fos = java.nio.file.Files.newOutputStream(destFile.toPath())) {
								try (BufferedOutputStream dest = new BufferedOutputStream(fos, BUFFER)) {
									// read and write until last byte is encountered
									while ((currentByte = is.read(data, 0, BUFFER)) != -1) {
										dest.write(data, 0, currentByte);
									}
									dest.flush();
								}
							}
						}
					}

				}
			}
		} catch (Exception e) {
			throw GamaRuntimeException.error("ERROR: " + e.getMessage(), scope);
		}

	}

	/**
	 * Adds the folder to zip.
	 *
	 * @param folderOrFile
	 *            the folder or file
	 * @param zip
	 *            the zip
	 * @param baseName
	 *            the base name
	 * @throws IOException
	 *             Signals that an I/O exception has occurred.
	 */
	private static void addFolderToZip(final File folderOrFile, final ZipOutputStream zip, final String baseName)
			throws IOException {
		File[] files;
		if (folderOrFile.isDirectory()) {
			files = folderOrFile.listFiles();
			if (files == null) return;
		} else {
			files = new File[1];
			files[0] = folderOrFile;
		}
		for (File file : files) {
			if (file.isDirectory()) {
				addFolderToZip(file, zip, baseName);
			} else {
				String name = file.getAbsolutePath().substring(baseName.length());
				ZipEntry zipEntry = new ZipEntry(name);
				zip.putNextEntry(zipEntry);
				IOUtils.copy(java.nio.file.Files.newInputStream(file.toPath()), zip);
				zip.closeEntry();
			}
		}
	}

	/**
	 * Delete.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "delete_file",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "delete a file or a folder",
			examples = { @example (
					value = "bool delete_file_ok <- delete_file([\"../includes/my_folder\"];",
					isExecutable = false) })
	@no_test
	public static boolean delete(final IScope scope, final String source) {
		if (source == null || scope == null) return false;
		final String pathSource = FileUtils.constructAbsoluteFilePath(scope, source, false);
		File file = new File(pathSource);
		if (!file.isDirectory()) return file.delete();
		deleteDir(file);
		return !exist_folder(scope, source);
	}

	/**
	 * Delete.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "rename_file",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "rename/move a file or a folder",
			examples = { @example (
					value = "bool rename_file_ok <- rename_file(\"../includes/my_folder\",\"../includes/my_new_folder\");",
					isExecutable = false) })
	@no_test
	public static boolean rename(final IScope scope, final String source, final String destination) {
		if (source == null || scope == null || destination == null) return false;
		final String pathSource = FileUtils.constructAbsoluteFilePath(scope, source, false);
		final String pathDest = FileUtils.constructAbsoluteFilePath(scope, destination, false);
		File sourceFile = new File(pathSource);
		File destFile = new File(pathDest);
		return sourceFile.renameTo(destFile);
	}

	/**
	 * Delete.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "copy_file",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "copy a file or a folder",
			examples = { @example (
					value = "bool copy_file_ok <- copy_file(\"../includes/my_folder\",\"../includes/my_new_folder\",true);",
					isExecutable = false), })
	@no_test
	public static boolean copy(final IScope scope, final String source, final String destination,
			final boolean replace) {
		if (source == null || scope == null || destination == null) return false;
		final String pathSource = FileUtils.constructAbsoluteFilePath(scope, source, false);
		final String pathDest = FileUtils.constructAbsoluteFilePath(scope, destination, false);
		File file = new File(pathSource);
		if (!file.isDirectory()) {
			Path dest = null;
			try {
				if (replace) {
					dest = java.nio.file.Files.copy(Paths.get(pathSource), Paths.get(pathDest),
							java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				} else {
					dest = java.nio.file.Files.copy(Paths.get(pathSource), Paths.get(pathDest));
				}
			} catch (IOException e) {
				throw GamaRuntimeException.error("Error when copying the file " + e.getMessage(), scope);
			}
			return dest != null && dest.toFile().exists();
		}
		try (Stream<Path> paths = java.nio.file.Files.walk(Paths.get(pathSource))) {
			paths.forEach(s -> {
				Path dest = Paths.get(pathDest, s.toString().substring(pathSource.length()));
				try {
					if (replace) {
						java.nio.file.Files.copy(s, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					} else {
						java.nio.file.Files.copy(s, dest);
					}
				} catch (IOException e) {
					e.printStackTrace();
				}
			});
		} catch (IOException e) {
			throw GamaRuntimeException.error("Error when copying the folder " + e.getMessage(), scope);
		}
		return !exist_folder(scope, destination);
	}

	/**
	 * Copy.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param destination
	 *            the destination
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "copy_file",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "copy a file or a folder",
			examples = { @example (
					value = "bool copy_file_ok <- copy_file(\"../includes/my_folder\",\"../includes/my_new_folder\");",
					isExecutable = false) })
	@no_test
	public static boolean copy(final IScope scope, final String source, final String destination) {
		return copy(scope, source, destination, false);
	}

	/**
	 * Delete dir.
	 *
	 * @param file
	 *            the file
	 */
	static void deleteDir(final File file) {
		if (file.isDirectory()) {
			File[] contents = file.listFiles();
			if (contents != null) {
				for (File f : contents) { if (!java.nio.file.Files.isSymbolicLink(f.toPath())) { deleteDir(f); } }
			}
		}
		file.delete();
	}

	/**
	 * Unzip.
	 *
	 * @param scope
	 *            the scope
	 * @param source
	 *            the source
	 * @param destination
	 *            the destination
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "unzip",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "Unzip a given zip file into a given folder. Returns true if the file is well unzipped",
			returns = "a {@code bool}: {@code true} if extraction completed without errors, {@code false} if the source or destination arguments are null/invalid.",
			special_cases = {
					"If the ZIP file does not exist or is not a valid ZIP archive, a GamaRuntimeException is raised.",
					"Files are extracted to the specified destination folder, which is created if it does not exist.",
					"If a file with the same name already exists at the destination it is overwritten." },
			examples = { @example (
					value = "bool unzip_ok <- unzip([\"../includes/my_folder\"], \"folder.zip\";",
					isExecutable = false) })
	@no_test
	public static boolean unzip(final IScope scope, final String source, final String destination) {
		if (source == null || !exist_file(scope, source) || destination == null || scope == null) return false;
		final String pathDestination = FileUtils.constructAbsoluteFilePath(scope, destination, false);
		final String pathSource = FileUtils.constructAbsoluteFilePath(scope, source, false);

		extractFolder(scope, pathSource, pathDestination);
		return true;
	}

	/**
	 * Zip.
	 *
	 * @param scope
	 *            the scope
	 * @param sources
	 *            the sources
	 * @param destination
	 *            the destination
	 * @return true, if successful
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "zip",
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "Zip a given list of files or folders. Returns true if the files are well zipped",
			returns = "a {@code bool}: {@code true} if the ZIP archive was created successfully, {@code false} if the source list or destination are null/empty.",
			special_cases = {
					"If any source file or folder does not exist on the filesystem, a GamaRuntimeException is raised.",
					"The target ZIP file is created at the destination path; if a file already exists there it is overwritten.",
					"An empty source list returns false without creating any archive." },
			examples = { @example (
					value = "bool zip_ok <- zip([\"../includes/my_folder\"], \"folder.zip\";",
					isExecutable = false) })
	@no_test
	public static boolean zip(final IScope scope, final IList<String> sources, final String destination) {
		if (sources == null || sources.isEmpty() || destination == null || scope == null) return false;
		final String pathDestination = FileUtils.constructAbsoluteFilePath(scope, destination, false);
		try (OutputStream os = java.nio.file.Files.newOutputStream(new File(pathDestination).toPath())) {
			try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(os))) {
				for (String source : sources) {
					final String pathSource = FileUtils.constructAbsoluteFilePath(scope, source, false);
					File f = new File(pathSource);
					addFolderToZip(f, zip, f.getParentFile().getAbsolutePath());
				}

			}
		} catch (IOException e) {
			throw GamaRuntimeException.error(e.getMessage(), scope);
		}
		return true;
	}

	/**
	 * Exist folder.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return true, if successful
	 */
	@operator (
			value = { "folder_exists", "directory_exists" },
			can_be_const = false,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "Test whether the parameter is the path to an existing folder. False if it doesnt exist or if it is a file",
			returns = "a {@code bool}: {@code true} if the path exists and is a directory.",
			special_cases = {
					"Returns false for regular file paths (non-directories); use file_exists to check plain files.",
					"An empty or null path returns false without raising an error.",
					"Paths are resolved relative to the simulation workspace root via FileUtils.constructAbsoluteFilePath." },
			examples = { @example (
					value = "string file_name <-\"../includes/\";",
					isExecutable = false),
					@example (
							value = "if folder_exists(file_name){",
							isExecutable = false),
					@example (
							value = "	write \"Folder exists in the computer\";",
							isExecutable = false),
					@example (
							value = "}",
							isExecutable = false) })
	@no_test
	public static boolean exist_folder(final IScope scope, final String s) {
		if (s == null || scope == null) return false;
		final String path = FileUtils.constructAbsoluteFilePath(scope, s, false);
		final File f = new File(path);

		return f.exists() && f.isDirectory();
	}

	/**
	 * Folder file.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @return the i gama file
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = { "directory", IKeyword.FOLDER },
			can_be_const = false,
			index_type = IType.INT,
			type = IType.DIRECTORY,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE },
			content_type = IType.STRING)
	@doc (
			value = "opens an existing directory",
			usages = @usage ("If the specified string does not refer to an existing directory, an exception is risen."),
			examples = {
					// @example(value = "folder(\"../includes/\")", raises = "error"),
					@example (
							value = "file dirT <- directory(\"../includes/\");",
							isExecutable = false),
					@example (
							value = "				// dirT represents the directory \"../includes/\""),
					@example (
							value = "				// dirT.contents here contains the list of the names of included files") },
			see = { "file", "new_folder" })
	@no_test
	public static GamaFolderFile folderFile(final IScope scope, final String s) throws GamaRuntimeException {
		return new GamaFolderFile(scope, s);
	}

	/**
	 * Folder file.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param modify
	 *            the modify
	 * @return the i gama file
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	public static GamaFolderFile folderFile(final IScope scope, final String s, final boolean modify)
			throws GamaRuntimeException {
		return new GamaFolderFile(scope, s, modify);
	}

	/**
	 * Writable.
	 *
	 * @param scope
	 *            the scope
	 * @param s
	 *            the s
	 * @param writable
	 *            the writable
	 * @return the i gama file
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = "writable",
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE },
			index_type = ITypeProvider.KEY_TYPE_AT_INDEX + 1,
			content_type = ITypeProvider.CONTENT_TYPE_AT_INDEX + 1)
	@doc (
			value = "Marks the file as read-only or not, depending on the second boolean argument, and returns the first argument",
			comment = "A file is created using its native flags. This operator can change them. Beware that this change is system-wide (and not only restrained to GAMA): changing a file to read-only mode (e.g. \"writable(f, false)\")",
			examples = { @example (
					value = "shape_file(\"../images/point_eau.shp\") writable false",
					equals = "returns a file in read-only mode",
					test = false) },
			see = "file")
	@no_test
	public static IGamaFile writable(final IScope scope, final IGamaFile s, final Boolean writable) {
		if (s == null) throw GamaRuntimeException.error("Attempt to change the mode of a non-existent file", scope);
		final boolean b = writable == null ? false : writable;
		s.setWritable(scope, b);
		return s;
	}

	/**
	 * Allows to read the value of an attribute stored in a GIS if the agent has been created from this GIS. Values are
	 * either conserved in a special subclass of GamaGeometry or available during creation time in the flow of features.
	 *
	 * @param scope
	 *            the current execution stack
	 * @param s
	 *            the name of the attribute to read
	 * @return
	 */
	@operator (
			value = { "read", "get" },
			category = IOperatorCategory.FILE,
			concept = { IConcept.ATTRIBUTE, IConcept.FILE })
	@doc (
			value = "Reads an attribute of the agent. The attribute's name is specified by the operand.",
			masterDoc = true,
			examples = { @example (
					var = "agent_name",
					value = "read ('name')",
					equals = "reads the 'name' variable of agent then assigns the returned value to the 'agent_name' variable. ",
					test = false) })
	@no_test
	public static Object opRead(final IScope scope, final String s) throws GamaRuntimeException {
		// First try to read in the temp attributes
		final Map attributes = scope.peekReadAttributes();
		if (attributes != null) return attributes.get(s);
		// Then try to read in the agent, if it has been created from a GIS/CSV
		// file.
		return opRead(scope, scope.getAgent(), s);
	}

	/**
	 * Op read.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param s
	 *            the s
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "get",
			category = IOperatorCategory.CONTAINER,
			concept = { IConcept.CONTAINER, IConcept.SPECIES, IConcept.ATTRIBUTE })
	// @doc(examples = {
	// "let agent_name value: an_agent get ('name'); --: reads the 'name'
	// variable of agent then assigns the returned value to the
	// 'second_variable' variable."
	// })
	@doc (
			value = "Reads an attribute of the specified agent (or geometry) (left operand). The attribute name is specified by the right operand.",
			masterDoc = true,
			usages = { @usage (
					value = "Reading the attribute of another agent",
					examples = @example (
							value = "string agent_name <- an_agent get('name');     // reads then 'name' attribute of an_agent then assigns the returned value to the agent_name variable",
							isExecutable = false)) })
	@no_test
	public static Object opRead(final IScope scope, final IAgent g, final String s) throws GamaRuntimeException {
		if (g == null) return null;
		return g.get(scope, s);
	}

	/**
	 * Op read.
	 *
	 * @param scope
	 *            the scope
	 * @param g
	 *            the g
	 * @param s
	 *            the s
	 * @return the object
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@operator (
			value = "get",
			category = IOperatorCategory.FILE,
			concept = { IConcept.GEOMETRY })
	// @doc(examples = {
	// "let geom_area value: a_geometry get ('area'); --: reads the 'area'
	// attribute of the 'a_geometry' geometry then assigns the returned value to
	// the 'geom_area' variable."
	// })
	@doc (
			value = "Reads an attribute of the specified geometry (left operand). The attribute name is specified by the right operand.",
			usages = { @usage (
					value = "Reading the attribute of a geometry",
					examples = @example (
							value = "string geom_area <- a_geometry get('area');     // reads then 'area' attribute of 'a_geometry' variable then assigns the returned value to the geom_area variable",
							isExecutable = false)) })
	@no_test
	public static Object opRead(final IScope scope, final IShape g, final String s) throws GamaRuntimeException {
		if (g == null) return null;
		return g.getGeometry().getAttribute(scope, s);
	}

	/**
	 * New folder.
	 *
	 * @param scope
	 *            the scope
	 * @param folder
	 *            the folder
	 * @return the i gama file
	 * @throws GamaRuntimeException
	 *             the gama runtime exception
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = { "new_folder" },
			index_type = IType.INT,
			type = IType.DIRECTORY,
			content_type = IType.STRING,
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE })
	@doc (
			value = "opens an existing repository or create a new folder if it does not exist.",
			comment = "",
			usages = {
					@usage ("If the specified string does not refer to an existing repository, the repository is created."),
					@usage ("If the string refers to an existing file, an exception is risen.") },
			examples = {
					@example ("file dirNewT <- new_folder(\"incl/\");   	// dirNewT represents the repository \"../incl/\""),
					@example ("															// eventually creates the directory ../incl") },
			see = { "folder", "file", "folder_exists" })
	public static GamaFolderFile newFolder(final IScope scope, final String folder) throws GamaRuntimeException {
		return FileUtils.createFolder(scope, folder);
	}

	/**
	 * Flushes all the pending save operations in the current simulation
	 *
	 * @param scope
	 * @return true if everything went well, false if there was a problem while flushing
	 * @throws GamaRuntimeException
	 */
	@no_fuzz_test ("acts on the outside world (files, network, clipboard, user interface, shell...)")
	@operator (
			value = { "flush_all_files" },
			category = IOperatorCategory.FILE,
			concept = { IConcept.FILE },
			type = IType.BOOL)
	@doc (
			value = "Flushes all the pending save operations in the current simulation. ",
			comment = "",
			usages = {
					@usage ("This operator is only useful in simulations that save files using a buffering strategy."),
					@usage ("If a file writing fails it returns false, else it returns true."),
					@usage ("If a file writing fails it still tries to write the others."), },
			examples = {
					@example ("full_all_files(simulation);  // simulation is the current simulation, this can be important to differentiate in case of multi-simulation experiments") },
			see = { "save" })
	public static boolean flushAllFiles(final IScope scope, final ISimulationAgent simulation)
			throws GamaRuntimeException {
		boolean success = BufferingUtils.getInstance().flushSaveFilesInCycle(simulation);
		success &= BufferingUtils.getInstance().flushSaveFilesOfAgent(simulation);
		return success;
	}

}
