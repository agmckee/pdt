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

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.dltk.core.IMethod;
import org.eclipse.dltk.core.IType;
import org.eclipse.dltk.core.ModelException;

/**
 * Remembers what the unimplemented-methods check learns about the supertypes of
 * a class, so that classes sharing ancestors don't recompute them.
 * <p>
 * Computing a type's methods includes the methods of its traits, which means
 * parsing the type's file; resolving a supertype name is an index query. Both
 * are repeated for every ancestor of every class checked, so in a large build
 * the same framework base classes are parsed and resolved again and again.
 * </p>
 * <p>
 * Instances are meant to live for one build (or one reconcile): the facts are
 * only valid while the files and the index don't change. They are thread safe,
 * as the participants of a build are shared by its worker threads. Two threads
 * may compute the same entry at the same time; the first one stored wins.
 * </p>
 */
public final class TypeHierarchyMemo {

	/**
	 * Upper bound on the number of entries of each map, so that a huge build
	 * keeps a bounded amount of model handles alive. Past it, facts are computed
	 * as if there were no memo.
	 */
	private static final int MAX_ENTRIES = 50_000;

	/** What the hierarchy walk needs to know about a type. */
	static final class TypeFacts {
		final int flags;
		final String[] superClasses;
		final IMethod[] methods;
		final String[] methodNames;
		final int[] methodFlags;
		final boolean[] constructors;

		TypeFacts(int flags, String[] superClasses, IMethod[] methods, String[] methodNames, int[] methodFlags,
				boolean[] constructors) {
			this.flags = flags;
			this.superClasses = superClasses;
			this.methods = methods;
			this.methodNames = methodNames;
			this.methodFlags = methodFlags;
			this.constructors = constructors;
		}
	}

	@FunctionalInterface
	interface SupertypeResolver {
		Collection<IType> resolve() throws ModelException;
	}

	private static final class SuperKey {
		final IType type;
		final String superClass;

		SuperKey(IType type, String superClass) {
			this.type = type;
			this.superClass = superClass;
		}

		@Override
		public boolean equals(Object obj) {
			return obj instanceof SuperKey other && type.equals(other.type) && superClass.equals(other.superClass);
		}

		@Override
		public int hashCode() {
			return Objects.hash(type, superClass);
		}
	}

	private final Map<IType, TypeFacts> facts = new ConcurrentHashMap<>();
	private final Map<SuperKey, Collection<IType>> supertypes = new ConcurrentHashMap<>();

	TypeFacts facts(IType type) throws ModelException {
		TypeFacts known = facts.get(type);
		if (known != null) {
			return known;
		}
		TypeFacts computed = computeFacts(type);
		if (facts.size() < MAX_ENTRIES) {
			known = facts.putIfAbsent(type, computed);
		}
		return known != null ? known : computed;
	}

	Collection<IType> supertypes(IType type, String superClass, SupertypeResolver resolver) throws ModelException {
		SuperKey key = new SuperKey(type, superClass);
		Collection<IType> known = supertypes.get(key);
		if (known != null) {
			return known;
		}
		Collection<IType> resolved = resolver.resolve();
		if (resolved == null) {
			resolved = List.of();
		} else {
			resolved = List.copyOf(resolved);
		}
		if (supertypes.size() < MAX_ENTRIES) {
			known = supertypes.putIfAbsent(key, resolved);
		}
		return known != null ? known : resolved;
	}

	static TypeFacts computeFacts(IType type) throws ModelException {
		IMethod[] methods = PHPModelUtils.getTypeMethod(type, "", false); //$NON-NLS-1$
		String[] names = new String[methods.length];
		int[] flags = new int[methods.length];
		boolean[] constructors = new boolean[methods.length];
		for (int i = 0; i < methods.length; i++) {
			names[i] = methods[i].getElementName();
			flags[i] = methods[i].getFlags();
			constructors[i] = PHPModelUtils.isConstructor(methods[i]);
		}
		return new TypeFacts(type.getFlags(), type.getSuperClasses(), methods, names, flags, constructors);
	}
}
