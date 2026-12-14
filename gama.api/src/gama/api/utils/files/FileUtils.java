/*******************************************************************************************************
 *
 * FileUtils.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.files;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

import org.eclipse.core.filesystem.EFS;
import org.eclipse.core.filesystem.IFileInfo;
import org.eclipse.core.filesystem.IFileStore;
import org.eclipse.core.filesystem.IFileSystem;
import org.eclipse.core.filesystem.URIUtil;
import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceVisitor;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Path;
import org.eclipse.emf.common.util.URI;

import com.google.common.collect.Iterables;

import gama.api.GAMA;
import gama.api.exceptions.GamaRuntimeException;
import gama.api.exceptions.GamaRuntimeFileException;
import gama.api.kernel.simulation.IExperimentAgent;
import gama.api.kernel.species.IModelSpecies;
import gama.api.runtime.scope.IScope;
import gama.api.types.file.GamaFolderFile;
import gama.api.ui.IStatusMessage;
import gama.api.utils.prefs.GamaPreferences;
import gama.dependencies.webb.Webb;
import gama.dependencies.webb.WebbException;
import gama.dev.DEBUG;

/**
 * The class FileUtils.
 *
 * @author drogoul
 * @since 20 dec. 2011
 *
 */
@SuppressWarnings ("deprecation")
public class FileUtils {

	/** The web. */
	public static final ThreadLocal<Webb> WEB = ThreadLocal.withInitial(Webb::create);

	/** The Constant URL_SEPARATOR_REPLACEMENT. */
	public static final String URL_SEPARATOR_REPLACEMENT = "+_+";

	/** The Constant COPY_OF. */
	public static final String COPY_OF = "copy of ";

	/** The Constant HOME. */
	public static final String HOME = "~";

	/** The Constant SEPARATOR. */
	public static final String SEPARATOR = "/";

	/** The Constant CACHE_FOLDER_PATH. */
	public static final IPath CACHE_FOLDER_PATH = new Path(".cache");

	/** The Constant CACHE_FOLDER_VARIABLE_NAME. */
	public static final String CACHE_FOLDER_VARIABLE_NAME = "CACHE_LOC";

	/** The Constant EXTERNAL_FOLDER_PATH. */
	public static final IPath EXTERNAL_FOLDER_PATH = new Path("external");

	/** The file system. */
	static IFileSystem FILE_SYSTEM = EFS.getLocalFileSystem();

	/** The user home. */
	static String USER_HOME = System.getProperty("user.home");

	/** The Constant CACHE. */
	static File CACHE;

	static {
		DEBUG.OFF();

	}

	/**
	 * Gets the GAMA download cache directory, initialising it on first call.
	 *
	 * <p>
	 * The cache lives at {@code <workspace>/.cache}. The workspace root location is obtained directly from
	 * {@link org.eclipse.core.resources.ResourcesPlugin#getWorkspace()} so that this method is safe to call at any
	 * time — including during Eclipse workspace startup before GAMA itself is initialized (e.g. from
	 * {@code CacheLocationProvider}).
	 * </p>
	 *
	 * <p>
	 * The {@code CACHE_LOC} workspace path variable is <em>not</em> set here. It is provided dynamically by
	 * {@code CacheLocationProvider} via the Eclipse {@code variableResolvers} extension point, which avoids any
	 * workspace metadata writes from this method.
	 * </p>
	 *
	 * @return the cache {@link File} directory (created if it does not exist)
	 */
	public static File getCache() {
		if (CACHE == null) {
			// Use ResourcesPlugin directly so this is safe even before GAMA.getWorkspaceManager() is set.
			final org.eclipse.core.runtime.IPath wsLoc =
					org.eclipse.core.resources.ResourcesPlugin.getWorkspace().getRoot().getLocation();
			CACHE = wsLoc.append(CACHE_FOLDER_PATH).toFile();
			if (!CACHE.exists()) { CACHE.mkdirs(); }
			// NOTE: CACHE_LOC path variable registration removed.
			// It is provided dynamically by CacheLocationProvider (PathVariableResolver extension point),
			// which means no workspace metadata write is needed here — eliminating a source of
			// "Workspace is closed" corruption on crash/force-quit.
		}
		return CACHE;
	}

	/**
	 * Checks if is absolute path.
	 *
	 * @param filePath
	 *            the file path
	 *
	 * @return true, if is absolute path
	 */
	static boolean isAbsolutePath(final String filePath) {
		// Fixes #2456
		return Paths.get(filePath).isAbsolute();
	}

	/** Upper bound for the per-experiment file-path resolution cache, to guard against unbounded growth. */
	private static final int MAX_CACHED_RESOLVED_PATHS = 2048;

	/**
	 * Constructs the absolute path of a (possibly relative) file name. When {@code mustExist} is {@code false}, the
	 * result does not depend on the file actually existing - only on the experiment's (fixed) working paths - so it is
	 * memoized in a per-experiment cache shared by all its simulations (see
	 * {@link IExperimentAgent#getResolvedFilePathCache()}). Existence-checked resolutions ({@code mustExist == true})
	 * are never cached, since their result depends on the current state of the filesystem and may create workspace
	 * links.
	 *
	 * @param scope
	 *            the scope
	 * @param filePath
	 *            the file path
	 * @param mustExist
	 *            whether the file is required to already exist
	 * @return the resolved absolute path
	 */
	static public String constructAbsoluteFilePath(final IScope scope, final String filePath, final boolean mustExist) {
		if (!mustExist && scope != null) {
			final IExperimentAgent exp = scope.getExperiment();
			if (exp != null) {
				final Map<String, String> cache = exp.getResolvedFilePathCache();
				final String hit = cache.get(filePath);
				if (hit != null) return hit;
				final String resolved = resolveAbsoluteFilePath(scope, filePath, false);
				if (resolved != null && !resolved.isEmpty()) {
					if (cache.size() >= MAX_CACHED_RESOLVED_PATHS) { cache.clear(); }
					cache.put(filePath, resolved);
				}
				return resolved;
			}
		}
		return resolveAbsoluteFilePath(scope, filePath, mustExist);
	}

	// Add a thin layer of workspace-based searching in order to resolve linked
	// resources.
	/**
	 * Construct absolute file path.
	 *
	 * @param scope
	 *            the scope
	 * @param filePath
	 *            the file path
	 * @param mustExist
	 *            the must exist
	 * @return the string
	 */
	// Should be able to catch most of the calls to relative resources as well
	static private String resolveAbsoluteFilePath(final IScope scope, final String filePath, final boolean mustExist) {
		String fp;
		if (filePath.startsWith(HOME)) {
			fp = filePath.replaceFirst(HOME, USER_HOME);
		} else {
			fp = filePath;
		}
		if (isAbsolutePath(fp)) {
			URI modelBase = null;
			if (scope != null) {
				final IModelSpecies m = scope.getModel();
				if (m != null) { modelBase = m.getURI(); }
			}
			final String file = findOutsideWorkspace(fp, modelBase, mustExist);
			if (file != null) // DEBUG.OUT("Hit with EFS-based search: " + file);
				return file;
		}
		if (scope != null) {
			final IExperimentAgent a = scope.getExperiment();
			// No need to search more if the experiment is null
			if (a == null) return fp;
			if (!a.isHeadless()) {
				// Necessary to ask the workspace for the containers as projects might be linked
				for (final String folder : a.getWorkingPaths()) {
					IContainer[] containers =
							GAMA.getWorkspaceManager().getRoot().findContainersForLocation(new Path(folder));
					for (IContainer container : containers) {
						final String file = findInWorkspace(fp, container, mustExist);
						if (file != null) {
							DEBUG.OUT("Hit with workspace-based search: " + file);
							return file;
						}
					}
				}
			}
		}

		DEBUG.OUT("Falling back to the old JavaIO based search");
		return constructAbsoluteFilePathAlternate(scope, fp, mustExist);
	}

	/**
	 * Construct absolute file path alternate.
	 *
	 * @param scope
	 *            the scope
	 * @param fp
	 *            the fp
	 * @param mustExist
	 *            the must exist
	 * @return the string
	 */
	static public String constructAbsoluteFilePathAlternate(final IScope scope, final String fp,
			final boolean mustExist) throws GamaRuntimeFileException {
		if (scope == null) return fp;
		String filePath = null;
		Iterable<String> baseDirectories = null;
		final IExperimentAgent a = scope.getExperiment();

		try {
			baseDirectories = Iterables.transform(a.getWorkingPaths(), each -> {
				try {
					String result = URLDecoder.decode(each, "UTF-8");
					return result.endsWith("/") ? result : result + "/";
				} catch (final UnsupportedEncodingException e1) {
					return each;
				}
			});
			filePath = URLDecoder.decode(fp, "UTF-8");
		} catch (final UnsupportedEncodingException e1) {
			filePath = fp;
		}
		final GamaRuntimeException ex =
				new GamaRuntimeFileException(scope, "File denoted by " + filePath + " not found.");
		File file = null;
		if (FileUtils.isAbsolutePath(filePath)) {
			file = new File(filePath);
			if (file.exists() || !mustExist) {
				try {
					return file.getCanonicalPath();
				} catch (final IOException e) {
					e.printStackTrace();
					return file.getAbsolutePath();
				}
			}
			final File[] roots = File.listRoots();
			for (final String baseDirectory : baseDirectories) {
				for (final File root : roots) {
					if (filePath.startsWith(root.getAbsolutePath())) {
						filePath = filePath.substring(root.getAbsolutePath().length());
					}
				}
				String completePath = baseDirectory + filePath;
				file = new File(completePath);
				if (file.exists()) {
					try {
						return file.getCanonicalPath();
					} catch (final IOException e) {
						e.printStackTrace();
						return file.getAbsolutePath();
					}
				}
				ex.addContext(file.getAbsolutePath());
			}
		} else {
			for (final String baseDirectory : baseDirectories) {
				file = new File(baseDirectory + filePath);
				if (file.exists()) {
					try {
						// We have to try if the test is necessary.
						if (scope.getExperiment().isHeadless()) // if (GAMA.isInHeadLessMode()) {
							return file.getAbsolutePath();
						return file.getCanonicalPath();

					} catch (final IOException e) {
						e.printStackTrace();
						return file.getAbsolutePath();
					}
				}

				ex.addContext(file.getAbsolutePath());
			}
			// We haven't found the file, but it may not exist. In that case, the
			// first directory is used as a reference.
			if (!mustExist) {
				try {
					return new File(Iterables.get(baseDirectories, 0) + filePath).getCanonicalPath();
				} catch (final IOException e) {}
			}
		}

		throw ex;
	}

	/**
	 * Find in workspace.
	 *
	 * @param fp
	 *            the fp
	 * @param container
	 *            the container
	 * @param mustExist
	 *            the must exist
	 * @return the string
	 */
	private static String findInWorkspace(final String fp, final IContainer container, final boolean mustExist) {
		final IPath full = container.getFullPath().append(fp);
		IResource file = GAMA.getWorkspaceManager().getRoot().getFile(full);
		if (!file.exists()) {
			// Might be a folder we're looking for
			file = GAMA.getWorkspaceManager().getRoot().getFolder(full);
		}
		if (!file.exists() && mustExist) return null;
		final IPath loc = file.getLocation();
		// cf. #2997
		if (loc == null) return fp;
		return loc.toString();
		// getLocation() works for regular and linked files
	}

	/**
	 * Find outside workspace.
	 *
	 * @param fp
	 *            the fp
	 * @param modelBase
	 *            the model base
	 * @param mustExist
	 *            the must exist
	 * @return the string
	 */
	private static String findOutsideWorkspace(final String fp, final URI modelBase, final boolean mustExist) {
		if (!mustExist) return fp;
		final IFileStore file = FILE_SYSTEM.getStore(new Path(fp));
		final IFileInfo info = file.fetchInfo();
		if (info.exists()) {
			final IFile linkedFile = createLinkToExternalFile(fp, modelBase);
			if (linkedFile == null) return fp;
			return linkedFile.getLocation().toFile().getAbsolutePath();
		}
		return null;
	}

	/**
	 * Creates the link to external file.
	 *
	 * @param path
	 *            the path
	 * @param workspaceResource
	 *            the workspace resource
	 * @return the i file
	 */
	public static IFile createLinkToExternalFile(final String path, final URI workspaceResource) {
		// Always try to return the full file, without creating a link, if the file
		// happens to be in the workspace
		// (manageable by it)
		final IPath filePath = new Path(path);
		final IFile[] resources = GAMA.getWorkspaceManager().getRoot().findFilesForLocation(filePath);
		if (resources.length > 0) return resources[0];

		final IFolder folder = createExternalFolder(workspaceResource);
		if (folder == null) return null;
		// We try to find an existing file linking to this uri (in case it has been
		// renamed, for instance)
		IFile file = findExistingLinkedFile(folder, path);
		if (file != null) return file;
		// We get the file with the same last name
		// If it already exists, we need to find it a new name as it doesnt point to the
		// same absolute file
		String fileName = new Path(path).lastSegment();
		if (fileName != null) {
			final int i = fileName.lastIndexOf(URL_SEPARATOR_REPLACEMENT);
			if (i > -1) { fileName = fileName.substring(i + URL_SEPARATOR_REPLACEMENT.length()); }
			file = correctlyNamedFile(folder, fileName);
		}
		return createLinkedFile(path, file);
	}

	/**
	 * Creates the link to external folder.
	 *
	 * @param path
	 *            the path
	 * @param workspaceResource
	 *            the workspace resource
	 * @return the i container
	 */
	public static IContainer createLinkToExternalFolder(final String path, final URI workspaceResource) {
		// Always try to return the full file, without creating a link, if the file
		// happens to be in the workspace
		// (manageable by it)
		final IPath filePath = new Path(path);
		final IContainer[] resources = GAMA.getWorkspaceManager().getRoot().findContainersForLocation(filePath);
		if (resources.length > 0) return resources[0];

		final IFolder folder = createExternalFolder(workspaceResource);
		if (folder == null) return null;
		// We try to find an existing file linking to this uri (in case it has been
		// renamed, for instance)
		IFolder file = findExistingLinkedFolder(folder, path);
		if (file != null) return file;
		// We get the file with the same last name
		// If it already exists, we need to find it a new name as it doesnt point to the
		// same absolute file
		String fileName = new Path(path).lastSegment();
		final int i = fileName.lastIndexOf(URL_SEPARATOR_REPLACEMENT);
		if (i > -1) { fileName = fileName.substring(i + URL_SEPARATOR_REPLACEMENT.length()); }
		file = correctlyNamedFolder(folder, fileName);
		return createLinkedFolder(path, file);
	}

	/**
	 * Returns a best guess URI based on the target string and an optional URI specifying from where the relative URI
	 * should be run. If existingResource is null, then the root of the workspace is used as the relative URI
	 *
	 * @param target
	 *            a String giving the path
	 * @param existingResource
	 *            the URI of the resource from which relative URIs should be interpreted
	 * @author Alexis Drogoul, July 2018
	 * @return an URI or null if it cannot be determined.
	 */
	public static URI getURI(final String target, final URI existingResource) {
		if (target == null) return null;
		try {
			final IPath path = Path.fromOSString(target);
			final IFileStore file = EFS.getLocalFileSystem().getStore(path);
			final IFileInfo info = file.fetchInfo();
			if (info.exists()) return URI.createFileURI(target);
			final URI first = URI.createURI(target, false);
			URI root;
			if (!existingResource.isPlatformResource()) {
				root = URI.createPlatformResourceURI(existingResource.toString(), false);
			} else {
				root = existingResource;
			}
			if (root == null) { root = GAMA.getWorkspaceManager().getWorkspaceURI(); }
			final URI iu = first.resolve(root);
			if (isFileExistingInWorkspace(iu)) return iu;
			return null;
		} catch (final Exception e) {
			return null;
		}
	}

	/**
	 * Escape file path.
	 *
	 * @param path
	 *            the path
	 * @return the string
	 */
	public static String escapeFilePath(final String path) {
		return path.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	/**
	 * Checks if is file existing in workspace.
	 *
	 * @param uri
	 *            the uri
	 * @return true, if is file existing in workspace
	 */
	public static boolean isFileExistingInWorkspace(final URI uri) {
		if (uri == null) return false;
		final IFile file = getWorkspaceFile(uri);
		if (file != null) return file.exists();
		return false;
	}

	/**
	 * Gets the file.
	 *
	 * @param path
	 *            the path
	 * @param root
	 *            the root
	 * @param mustExist
	 *            the must exist
	 * @return the file
	 */
	public static IFile getFile(final String path, final URI root, final boolean mustExist) {
		final URI uri = getURI(path, root);
		if (uri != null) {
			if (uri.isPlatformResource()) return getWorkspaceFile(uri);
			return createLinkToExternalFile(path, root);
		}
		return null;
	}

	/**
	 * Gets the folder.
	 *
	 * @param path
	 *            the path
	 * @param root
	 *            the root
	 * @param mustExist
	 *            the must exist
	 * @return the folder
	 */
	public static IContainer getFolder(final String path, final URI root, final boolean mustExist) {
		final URI uri = getURI(path, root);
		if (uri != null) {
			if (uri.isPlatformResource()) return getWorkspaceFolder(uri);
			return createLinkToExternalFolder(path, root);
		}
		return null;
	}

	/**
	 * Creates the linked file.
	 *
	 * @param path
	 *            the path
	 * @param file
	 *            the file
	 * @return the i file
	 */
	private static IFile createLinkedFile(final String path, final IFile file) {
		if (file == null) return null;
		java.net.URI resolvedURI = null;
		final java.net.URI javaURI = URIUtil.toURI(path);
		try {
			resolvedURI = GAMA.getWorkspaceManager().getRoot().getPathVariableManager().convertToRelative(javaURI, true,
					null);
		} catch (final CoreException e1) {
			resolvedURI = javaURI;
		}
		try {
			file.createLink(resolvedURI, IResource.NONE, null);
		} catch (final Exception e) {
			DEBUG.ERR("Could not create workspace link for " + path, e);
			return null;
		}
		return file;
	}

	/**
	 * Creates the linked folder.
	 *
	 * @param path
	 *            the path
	 * @param file
	 *            the file
	 * @return the i folder
	 */
	private static IFolder createLinkedFolder(final String path, final IFolder file) {
		java.net.URI resolvedURI = null;
		final java.net.URI javaURI = URIUtil.toURI(path);
		try {
			resolvedURI = GAMA.getWorkspaceManager().getRoot().getPathVariableManager().convertToRelative(javaURI, true,
					null);
		} catch (final CoreException e1) {
			resolvedURI = javaURI;
		}
		try {
			file.createLink(resolvedURI, IResource.NONE, null);
		} catch (final CoreException e) {
			DEBUG.ERR("Could not create workspace folder link for " + path, e);
			return null;
		}
		return file;
	}

	/**
	 * Correctly named file.
	 *
	 * @param folder
	 *            the folder
	 * @param fileName
	 *            the file name
	 * @return the i file
	 */
	private static IFile correctlyNamedFile(final IFolder folder, final String fileName) {
		IFile file;
		String fn = fileName;
		do {
			file = folder.getFile(fn);
			fn = COPY_OF + fn;
		} while (file.exists());
		return file;
	}

	/**
	 * Correctly named folder.
	 *
	 * @param folder
	 *            the folder
	 * @param fileName
	 *            the file name
	 * @return the i folder
	 */
	private static IFolder correctlyNamedFolder(final IFolder folder, final String fileName) {
		IFolder file;
		String fn = fileName;
		do {
			file = folder.getFolder(fn);
			fn = COPY_OF + fn;
		} while (file.exists());
		return file;
	}

	/**
	 * Find existing linked file.
	 *
	 * @param folder
	 *            the folder
	 * @param name
	 *            the name
	 * @return the i file
	 */
	private static IFile findExistingLinkedFile(final IFolder folder, final String name) {
		final IFile[] result = new IFile[1];
		try {
			folder.accept((IResourceVisitor) resource -> {
				if (resource.isLinked()) {
					final String p = resource.getLocation().toString();
					if (p.equals(name)) {
						result[0] = (IFile) resource;
						return false;
					}
				}
				return true;
			}, IResource.DEPTH_INFINITE, IResource.FILE);
		} catch (final CoreException e1) {
			DEBUG.ERR("Error scanning workspace for linked file " + name, e1);
		}
		return result[0];
	}

	/**
	 * Find existing linked folder.
	 *
	 * @param folder
	 *            the folder
	 * @param name
	 *            the name
	 * @return the i folder
	 */
	private static IFolder findExistingLinkedFolder(final IFolder folder, final String name) {
		final IFolder[] result = new IFolder[1];
		try {
			folder.accept((IResourceVisitor) resource -> {
				if (resource.isLinked()) {
					final String p = resource.getLocation().toString();
					if (p.equals(name)) {
						result[0] = (IFolder) resource;
						return false;
					}
				}
				return true;
			}, IResource.DEPTH_INFINITE, IResource.FOLDER);
		} catch (final CoreException e1) {
			DEBUG.ERR("Error scanning workspace for linked folder " + name, e1);
		}
		return result[0];
	}

	/**
	 * Creates the external folder.
	 *
	 * @param workspaceResource
	 *            the workspace resource
	 * @return the i folder
	 */
	private static IFolder createExternalFolder(final URI workspaceResource) {
		if (workspaceResource == null || !isFileExistingInWorkspace(workspaceResource)) return null;
		final IFile root = getWorkspaceFile(workspaceResource);
		final IProject project = root.getProject();
		if (!project.exists()) return null;
		final IFolder folder = project.getFolder(EXTERNAL_FOLDER_PATH);
		if (!folder.exists()) {
			try {
				folder.create(true, true, null);
			} catch (final CoreException e) {
				DEBUG.ERR("Could not create external folder in workspace", e);
				return null;
			}
		}
		return folder;
	}

	/**
	 * Gets the workspace file.
	 *
	 * @param uri
	 *            the uri
	 * @return the workspace file
	 */
	public static IFile getWorkspaceFile(final URI uri) {
		final IPath uriAsPath = new Path(URI.decode(uri.toString()));
		IFile file;
		try {
			file = GAMA.getWorkspaceManager().getRoot().getFile(uriAsPath);
		} catch (final Exception e1) {
			return null;
		}
		if (file != null && file.exists()) return file;
		final String uriAsText = uri.toPlatformString(true);
		final IPath path = uriAsText != null ? new Path(uriAsText) : null;
		if (path == null) return null;
		try {
			file = GAMA.getWorkspaceManager().getRoot().getFile(path);
		} catch (final Exception e) {
			return null;
		}
		if (file != null && file.exists()) return file;
		return null;
	}

	/**
	 * Gets the workspace folder.
	 *
	 * @param uri
	 *            the uri
	 * @return the workspace folder
	 */
	public static IFolder getWorkspaceFolder(final URI uri) {
		final IPath uriAsPath = new Path(URI.decode(uri.toString()));
		IFolder file;
		try {
			file = GAMA.getWorkspaceManager().getRoot().getFolder(uriAsPath);
		} catch (final Exception e1) {
			return null;
		}
		if (file != null && file.exists()) return file;
		final String uriAsText = uri.toPlatformString(true);
		final IPath path = uriAsText != null ? new Path(uriAsText) : null;
		if (path == null) return null;
		try {
			file = GAMA.getWorkspaceManager().getRoot().getFolder(path);
		} catch (final Exception e) {
			return null;
		}
		if (file != null && file.exists()) return file;
		return null;
	}

	/**
	 * Construct absolute temp file path.
	 *
	 * @param scope
	 *            the scope
	 * @param url
	 *            the url
	 * @return the string
	 */
	public static String constructAbsoluteTempFilePath(final IScope scope, final URL url) {
		String query = url.getQuery();
		if (query != null) { query = "?" + query; }
		long q = checkSum(query);
		String suffix = q == 0l ? "" : String.valueOf(q);
		return getCache().getAbsolutePath() + SEPARATOR + url.getHost() + URL_SEPARATOR_REPLACEMENT
				+ url.getPath().replace(SEPARATOR, URL_SEPARATOR_REPLACEMENT) + suffix;

	}

	/**
	 * Construct relative temp file path.
	 *
	 * @param scope
	 *            the scope
	 * @param url
	 *            the url
	 * @return the string
	 */
	private static String constructRelativeTempFilePath(final IScope scope, final URL url) {
		String query = url.getQuery();
		long q = checkSum(query);
		String suffix = q == 0l ? "" : String.valueOf(q);
		return CACHE_FOLDER_VARIABLE_NAME + SEPARATOR + url.getHost() + URL_SEPARATOR_REPLACEMENT
				+ url.getPath().replace(SEPARATOR, URL_SEPARATOR_REPLACEMENT) + suffix;

	}

	/**
	 * Check sum. Provides a unique long number for query strings
	 *
	 * @param string
	 *            the string
	 * @return the long
	 */
	private static long checkSum(final String string) {
		if (string == null) return 0;
		long h = 1125899906842597L; // prime
		int len = string.length();
		for (int i = 0; i < len; i++) { h = 31 * h + string.charAt(i); }
		return h;
	}

	/**
	 * Clean cache.
	 */
	public static void cleanCache() {
		if (GamaPreferences.External.CORE_HTTP_EMPTY_CACHE.getValue()) {
			final File[] files = getCache().listFiles();
			if (files != null) {
				for (final File f : files) {
					if (!f.isDirectory()) {
						try {
							f.delete();
						} catch (final Throwable e) {
							e.printStackTrace();
						}
					}
				}
			}
		}
	}

	/**
	 * Checks if is directory or null external file.
	 *
	 * @param path
	 *            the path
	 * @return true, if is directory or null external file
	 */
	public static boolean isDirectoryOrNullExternalFile(final String path) {
		final IFileStore external = FILE_SYSTEM.getStore(new Path(path));
		final IFileInfo info = external.fetchInfo();
		if (info.isDirectory() || !info.exists()) return true;
		return false;
	}

	/**
	 * Fetch to temp file. Downloads a remote resource identified by the given URL into a local temp file inside the
	 * GAMA cache directory, and returns the absolute filesystem path of that file. Uses the absolute cache path
	 * directly (bypassing Eclipse's PathVariableManager) so that it is safe to call from any thread, including the
	 * experiment initialization thread. Ensures the cache directory exists, cleans up any pre-existing or partially
	 * written file on failure, and reports progress through the status bar.
	 *
	 * @param scope
	 *            the scope
	 * @param url
	 *            the url of the remote resource to download
	 * @return the absolute filesystem path of the downloaded temp file
	 * @throws GamaRuntimeException
	 *             if the download or file writing fails
	 */
	@SuppressWarnings ("deprecation")
	public static String fetchToTempFile(final IScope scope, final URL url) {
		// Use the absolute filesystem path directly — avoids all Eclipse workspace interactions
		// (PathVariableManager.resolvePath) from the experiment thread, which was causing
		// "Workspace is closed" state corruption on error or interruption.
		final String pathName = constructAbsoluteTempFilePath(scope, url);
		final String urlPath = url.toExternalForm();
		final String status = "Downloading file " + urlPath.substring(urlPath.lastIndexOf(SEPARATOR));
		scope.getGui().getStatus().beginTask(status, IStatusMessage.DOWNLOAD_ICON);
		final Webb web = WEB.get();
		final java.nio.file.Path p = new File(pathName).toPath();
		try {
			try (InputStream in = web.get(urlPath).ensureSuccess()
					.connectTimeout(GamaPreferences.External.CORE_HTTP_CONNECT_TIMEOUT.getValue())
					.readTimeout(GamaPreferences.External.CORE_HTTP_READ_TIMEOUT.getValue())
					.retry(GamaPreferences.External.CORE_HTTP_RETRY_NUMBER.getValue(), true).asStream().getBody()) {
				// Ensure the cache directory exists
				final java.nio.file.Path parent = p.getParent();
				if (parent != null && !Files.exists(parent)) { Files.createDirectories(parent); }
				// Remove any stale or previously partially-downloaded file
				if (Files.exists(p)) { Files.delete(p); }
				Files.copy(in, p);
			}
		} catch (final IOException | WebbException e) {
			// Clean up any partially-written temp file so the next attempt re-downloads cleanly
			try { Files.deleteIfExists(p); } catch (final IOException ignored) {}
			final GamaRuntimeException error = GamaRuntimeException.error(describeDownloadFailure(urlPath, e), scope);
			error.initCause(e);
			throw error;
		} finally {
			scope.getGui().getStatus().endTask(status, IStatusMessage.DOWNLOAD_ICON);
		}
		return pathName;
	}

	/** Maximum number of characters of a server error response included in download error messages. */
	private static final int MAX_ERROR_BODY_LENGTH = 400;

	/**
	 * Builds a user-readable description of a failed download, including the HTTP status and the explanation sent by
	 * the server when available. Credentials passed as query parameters are redacted from the reported URL.
	 *
	 * @param urlPath
	 *            the requested URL
	 * @param e
	 *            the exception raised by the download
	 * @return the message to report
	 */
	private static String describeDownloadFailure(final String urlPath, final Exception e) {
		final StringBuilder sb = new StringBuilder("Unable to download ").append(redactUrlCredentials(urlPath));
		if (e instanceof WebbException we && we.getResponse() != null) {
			final var response = we.getResponse();
			sb.append(": the server answered HTTP ").append(response.getStatusCode());
			final String message = response.getResponseMessage();
			if (message != null && !message.isBlank()) { sb.append(' ').append(message); }
			sb.append(switch (response.getStatusCode()) {
				case 401, 403 -> " (access denied: the credentials or API key may be missing, invalid or expired)";
				case 404 -> " (resource not found)";
				case 429 -> " (too many requests: the service quota may have been exceeded)";
				default -> "";
			});
			final String body = readErrorBody(response.getErrorBody());
			if (!body.isEmpty()) { sb.append(". Server response: ").append(body); }
		} else {
			Throwable cause = e;
			while (cause instanceof WebbException && cause.getCause() != null) { cause = cause.getCause(); }
			sb.append(": ").append(cause.getClass().getSimpleName());
			if (cause.getMessage() != null) { sb.append(" - ").append(cause.getMessage()); }
		}
		return sb.toString();
	}

	/**
	 * Reads and condenses the error body returned by a server, closing it if it is a stream.
	 *
	 * @param errorBody
	 *            the error body (stream, bytes or string)
	 * @return a single-line, possibly truncated, textual version of the body, or an empty string
	 */
	private static String readErrorBody(final Object errorBody) {
		String text = switch (errorBody) {
			case null -> "";
			case String s -> s;
			case byte[] bytes -> new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
			case InputStream in -> {
				try (in) {
					yield new String(in.readNBytes(MAX_ERROR_BODY_LENGTH * 4), java.nio.charset.StandardCharsets.UTF_8);
				} catch (final IOException ex) {
					yield "";
				}
			}
			default -> errorBody.toString();
		};
		text = text.replaceAll("\\s+", " ").strip();
		if (text.length() > MAX_ERROR_BODY_LENGTH) { text = text.substring(0, MAX_ERROR_BODY_LENGTH) + "..."; }
		return text;
	}

	/**
	 * Replaces the values of query parameters that look like credentials (keys, tokens, secrets, passwords,
	 * signatures) so that they do not appear in error messages.
	 *
	 * @param urlPath
	 *            the URL
	 * @return the URL with credential values replaced by "***"
	 */
	private static String redactUrlCredentials(final String urlPath) {
		return urlPath.replaceAll("(?i)([?&][^=&]*(?:key|token|secret|password|sig)[^=&]*=)[^&#]*", "$1***");
	}

	/**
	 * @param scope
	 * @param folder
	 * @return
	 */
	public static GamaFolderFile createFolder(final IScope scope, final String folder) {
		String theName = FileUtils.constructAbsoluteFilePath(scope, folder, false);
		final File file = new File(theName);
		if (file.exists() && !file.isDirectory()) throw GamaRuntimeException
				.error("The folder " + folder + " can not overwrite a file with the same name", scope);
		if (!file.exists()) { file.mkdirs(); }
		return new GamaFolderFile(scope, folder);
	}

}
