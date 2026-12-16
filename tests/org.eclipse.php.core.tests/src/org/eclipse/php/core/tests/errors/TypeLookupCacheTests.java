/*******************************************************************************
 * Copyright (c) 2026 Eclipse PDT contributors and others.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.php.core.tests.errors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.dltk.compiler.problem.DefaultProblemFactory;
import org.eclipse.dltk.core.DLTKCore;
import org.eclipse.dltk.core.builder.IBuildParticipant;
import org.eclipse.dltk.core.builder.IBuildParticipantExtension;
import org.eclipse.dltk.internal.core.builder.BuildParticipantManager;
import org.eclipse.dltk.internal.core.builder.BuildParticipantManager.BuildParticipantResult;
import org.eclipse.dltk.internal.core.builder.SourceModuleBuildContext;
import org.eclipse.php.internal.core.project.PHPNature;
import org.eclipse.php.internal.core.compiler.ast.visitor.ValidatorVisitor;
import org.eclipse.dltk.core.IScriptProject;
import org.eclipse.dltk.core.ISourceModule;
import org.eclipse.dltk.core.IType;
import org.eclipse.dltk.core.ModelException;
import org.eclipse.dltk.core.index2.search.ISearchEngine.MatchRule;
import org.eclipse.dltk.core.search.IDLTKSearchScope;
import org.eclipse.dltk.core.search.SearchEngine;
import org.eclipse.php.core.PHPVersion;
import org.eclipse.php.core.tests.TestUtils;
import org.eclipse.php.internal.core.PHPCoreConstants;
import org.eclipse.php.internal.core.model.PHPModelAccess;
import org.eclipse.php.internal.core.typeinference.PHPModelUtils;
import org.eclipse.php.internal.core.typeinference.TypeLookupCache;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The validator's per-build type lookups must give the same answers as the
 * lookups they replace.
 */
public class TypeLookupCacheTests {

	private static final String[] NAMES = { "\\Plain", "\\IFace", "\\Tr", "\\Dup", "\\Missing", "\\NS\\Sub\\Foo",
			"\\NS\\Sub\\Tr2", "\\NS\\Sub\\Missing", "\\Other\\Foo", "\\plain", "\\Exception" };
	/** Names {@link TypeLookupCache#typeOrTraitExists} answers but {@link TypeLookupCache#typesAndTraits} doesn't. */
	private static final String[] EXISTENCE_ONLY = { "\\" };

	private IProject project;
	private IScriptProject scriptProject;
	private ISourceModule user;

	@Before
	public void setUp() throws CoreException {
		project = TestUtils.createProject("TypeLookupCacheTests");
		TestUtils.setProjectPHPVersion(project, PHPVersion.getLatestVersion());
		TestUtils.createFile(project, "a.php", "<?php\nclass Plain {}\ninterface IFace {}\ntrait Tr {}\nclass Dup {}\n");
		TestUtils.createFile(project, "b.php", "<?php\nclass Dup {}\n");
		TestUtils.createFile(project, "c.php", "<?php\nnamespace NS\\Sub;\nclass Foo {}\ntrait Tr2 {}\n");
		TestUtils.createFile(project, "user.php",
				"<?php\nnamespace Other;\nuse NS\\Sub\\Foo;\nuse Missing\\Thing;\nfunction f(Foo $a, Thing $b) { return \\Plain::class; }\nnew Foo();\n");
		TestUtils.waitForIndexer();
		TestUtils.waitForAutoBuild();
		scriptProject = DLTKCore.create(project);
		user = DLTKCore.createSourceModuleFrom(project.getFile("user.php"));
	}

	@After
	public void tearDown() {
		TestUtils.deleteProject(project);
	}

	@Test
	public void existenceMatchesGetTypesAndGetTraits() throws Exception {
		TypeLookupCache cache = new TypeLookupCache(scriptProject);
		List<String> names = new ArrayList<>(List.of(NAMES));
		names.addAll(List.of(EXISTENCE_ONLY));
		for (int round = 0; round < 2; round++) {
			for (String name : names) {
				boolean expected = PHPModelUtils.getTypes(name, user, 0, null).length > 0
						|| PHPModelUtils.getTraits(name, user, 0, null, null).length > 0;
				assertEquals(name, expected, cache.typeOrTraitExists(name));
			}
		}
		assertEquals(Boolean.TRUE, cache.typeOrTraitExists("\\Tr"));
		assertEquals(Boolean.FALSE, cache.typeOrTraitExists("\\Missing"));
	}

	@Test
	public void typesAndTraitsMatchGetTypesAndGetTraits() throws Exception {
		TypeLookupCache cache = new TypeLookupCache(scriptProject);
		for (int round = 0; round < 2; round++) {
			for (String name : NAMES) {
				List<IType> expected = new ArrayList<>();
				expected.addAll(List.of(PHPModelUtils.getTypes(name, user, 0, null)));
				expected.addAll(List.of(PHPModelUtils.getTraits(name, user, 0, null, null)));
				assertEquals(name, describe(expected), describe(List.of(cache.typesAndTraits(name))));
			}
		}
		assertEquals(2, cache.typesAndTraits("\\Dup").length);
	}

	@Test
	public void namesThatArentFullyQualifiedAreLeftToTheCaller() {
		TypeLookupCache cache = new TypeLookupCache(scriptProject);
		assertNull(cache.typeOrTraitExists("Plain"));
		assertNull(cache.typesAndTraits("NS\\Sub\\Foo"));
		assertNull(cache.typesAndTraits("\\"));
	}

	@Test
	public void hasTypesAndHasTraitsMatchFind() {
		IDLTKSearchScope scope = SearchEngine.createSearchScope(scriptProject);
		PHPModelAccess access = PHPModelAccess.getDefault();
		String[][] names = { { PHPCoreConstants.GLOBAL_NAMESPACE, "Plain" },
				{ PHPCoreConstants.GLOBAL_NAMESPACE, "IFace" }, { PHPCoreConstants.GLOBAL_NAMESPACE, "Tr" },
				{ PHPCoreConstants.GLOBAL_NAMESPACE, "Dup" }, { PHPCoreConstants.GLOBAL_NAMESPACE, "Missing" },
				{ "NS\\Sub", "Foo" }, { "NS\\Sub", "Tr2" }, { "NS\\Sub", "Missing" } };
		int found = 0;
		for (String[] n : names) {
			boolean types = access.findTypes(n[0], n[1], MatchRule.EXACT, 0, 0, scope, null).length > 0;
			boolean traits = access.findTraits(n[0], n[1], MatchRule.EXACT, 0, 0, scope, null).length > 0;
			assertEquals(n[1] + " types", types, access.hasTypes(n[0], n[1], MatchRule.EXACT, 0, 0, scope, null));
			assertEquals(n[1] + " traits", traits, access.hasTraits(n[0], n[1], MatchRule.EXACT, 0, 0, scope, null));
			found += types || traits ? 1 : 0;
		}
		assertTrue("fixture sanity", found == 6);
	}

	@Test
	public void validatorBuildPutsTheCacheInTheContext() throws Exception {
		ISourceModule module = DLTKCore.createSourceModuleFrom(project.getFile("user.php"));
		BuildParticipantResult participants = BuildParticipantManager.getBuildParticipants(scriptProject,
				PHPNature.ID);
		SourceModuleBuildContext context = new SourceModuleBuildContext(new DefaultProblemFactory(), module,
				IBuildParticipantExtension.FULL_BUILD, null);
		List<String> ran = new ArrayList<>();
		for (IBuildParticipant participant : participants.participants) {
			participant.build(context);
			ran.add(participant.getClass().getName());
		}
		assertTrue(ran.toString(), context.get(ValidatorVisitor.TYPE_HIERARCHY_MEMO) != null);
		Object cache = context.get(ValidatorVisitor.TYPE_LOOKUP_CACHE);
		assertTrue(ran.toString(), cache != null);
		// the validator answered "does \Other\Foo exist?" from the cache
		java.lang.reflect.Field field = TypeLookupCache.class.getDeclaredField("exists");
		field.setAccessible(true);
		java.lang.reflect.Field typesField = TypeLookupCache.class.getDeclaredField("typesAndTraits");
		typesField.setAccessible(true);
		String state = "exists=" + field.get(cache) + " typesAndTraits=" + typesField.get(cache);
		java.util.Map<?, ?> exists = (java.util.Map<?, ?>) field.get(cache);
		assertEquals(state, Boolean.TRUE, exists.get("\\NS\\Sub\\Foo"));
		assertEquals(state, Boolean.FALSE, exists.get("\\Missing\\Thing"));
		assertEquals(state, Boolean.TRUE, exists.get("\\Plain"));
	}

	private static List<String> describe(List<IType> types) throws ModelException {
		List<String> result = new ArrayList<>();
		for (IType type : types) {
			result.add(type.getPath() + "#" + type.getElementName() + "/" + type.getFlags());
		}
		return result;
	}
}
