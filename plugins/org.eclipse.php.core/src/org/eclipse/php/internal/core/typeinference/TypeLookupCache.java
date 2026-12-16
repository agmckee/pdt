/*******************************************************************************
 * Copyright (c) 2026 Eclipse PDT contributors and others.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.php.internal.core.typeinference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.dltk.core.IScriptProject;
import org.eclipse.dltk.core.IType;
import org.eclipse.dltk.core.index2.search.ISearchEngine.MatchRule;
import org.eclipse.dltk.core.search.IDLTKSearchScope;
import org.eclipse.dltk.core.search.SearchEngine;
import org.eclipse.php.core.compiler.ast.nodes.NamespaceReference;
import org.eclipse.php.internal.core.PHPCoreConstants;
import org.eclipse.php.internal.core.model.PHPModelAccess;

/**
 * Answers "which types (or traits) have this fully qualified name?" and "does
 * one exist?" for the files of one build of one project, remembering the
 * answers.
 * <p>
 * Only fully qualified names (starting with <code>\</code>) are handled: for
 * those, {@link PHPModelUtils#getTypes} and {@link PHPModelUtils#getTraits}
 * search the project's scope by name only, so the answer is the same for every
 * file of the project. For any other name the methods return <code>null</code>
 * and the caller should use {@link PHPModelUtils} as before.
 * </p>
 * <p>
 * Instances are meant to live for one build (or reconcile) of one project: the
 * answers are only valid while the index doesn't change. They are thread safe;
 * two threads may compute the same answer at the same time.
 * </p>
 */
public final class TypeLookupCache {

	private static final int MAX_ENTRIES = 200_000;
	private static final String GLOBAL_PREFIX = String.valueOf(NamespaceReference.NAMESPACE_SEPARATOR);

	private final IScriptProject project;
	private volatile IDLTKSearchScope scope;
	private final Map<String, Boolean> exists = new ConcurrentHashMap<>();
	private final Map<String, List<IType>> typesAndTraits = new ConcurrentHashMap<>();

	public TypeLookupCache(IScriptProject project) {
		this.project = project;
	}

	/**
	 * Whether a type or a trait with this fully qualified name exists, the same
	 * as <code>getTypes(name, ...).length > 0 || getTraits(name, ...).length >
	 * 0</code> for a file of this project.
	 *
	 * @return the answer, or <code>null</code> if <code>name</code> isn't
	 *         fully qualified
	 */
	public Boolean typeOrTraitExists(String name) {
		// "\" alone (an empty name in the global namespace) is accepted too:
		// the search then has no name constraint and lists every global type,
		// so answering it here with a search that stops at the first match is
		// much cheaper than the per-file search it replaces
		if (!isFullyQualified(name) && !GLOBAL_PREFIX.equals(name)) {
			return null;
		}
		Boolean known = exists.get(name);
		if (known != null) {
			return known;
		}
		List<IType> types = typesAndTraits.get(name);
		if (types != null) {
			return !types.isEmpty();
		}
		String[] parts = split(name);
		PHPModelAccess access = PHPModelAccess.getDefault();
		boolean found = access.hasTypes(parts[0], parts[1], MatchRule.EXACT, 0, 0, scope(), null)
				|| access.hasTraits(parts[0], parts[1], MatchRule.EXACT, 0, 0, scope(), null);
		if (exists.size() < MAX_ENTRIES) {
			exists.putIfAbsent(name, found);
		}
		return found;
	}

	/**
	 * The types followed by the traits with this fully qualified name (not
	 * <code>\</code> alone, which would mean keeping every global type), the
	 * same as <code>getTypes(name, ...)</code> followed by
	 * <code>getTraits(name, ...)</code> for a file of this project.
	 *
	 * @return a new array, or <code>null</code> if <code>name</code> isn't
	 *         fully qualified
	 */
	public IType[] typesAndTraits(String name) {
		if (!isFullyQualified(name)) {
			return null;
		}
		List<IType> known = typesAndTraits.get(name);
		if (known == null) {
			String[] parts = split(name);
			PHPModelAccess access = PHPModelAccess.getDefault();
			List<IType> found = new ArrayList<>();
			found.addAll(Arrays.asList(access.findTypes(parts[0], parts[1], MatchRule.EXACT, 0, 0, scope(), null)));
			found.addAll(Arrays.asList(access.findTraits(parts[0], parts[1], MatchRule.EXACT, 0, 0, scope(), null)));
			known = List.copyOf(found);
			if (typesAndTraits.size() < MAX_ENTRIES) {
				List<IType> raced = typesAndTraits.putIfAbsent(name, known);
				if (raced != null) {
					known = raced;
				}
			}
		}
		return known.toArray(new IType[known.size()]);
	}

	private static boolean isFullyQualified(String name) {
		return name != null && name.length() > 1 && name.charAt(0) == NamespaceReference.NAMESPACE_SEPARATOR;
	}

	/**
	 * Splits <code>\A\B\C</code> into <code>A\B</code> and <code>C</code>, the
	 * way {@link PHPModelUtils#getTypes} does for fully qualified names.
	 */
	private static String[] split(String name) {
		String fullName = name.substring(1);
		String namespace = PHPModelUtils.extractNameSpaceName(fullName);
		if (namespace == null) {
			namespace = PHPCoreConstants.GLOBAL_NAMESPACE;
		}
		return new String[] { namespace, PHPModelUtils.extractElementName(fullName) };
	}

	private IDLTKSearchScope scope() {
		IDLTKSearchScope result = scope;
		if (result == null) {
			result = SearchEngine.createSearchScope(project);
			scope = result;
		}
		return result;
	}
}
