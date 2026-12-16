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
import static org.junit.Assert.assertFalse;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.dltk.core.DLTKCore;
import org.eclipse.dltk.core.IMethod;
import org.eclipse.dltk.core.ISourceModule;
import org.eclipse.dltk.core.IType;
import org.eclipse.php.core.PHPVersion;
import org.eclipse.php.core.tests.TestUtils;
import org.eclipse.php.internal.core.compiler.ast.parser.PHPProblemIdentifier;
import org.eclipse.php.internal.core.typeinference.PHPModelUtils;
import org.eclipse.php.internal.core.typeinference.TypeHierarchyMemo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The unimplemented-methods check shares facts about supertypes between the
 * classes of a build. Classes sharing ancestors must still each get their own,
 * correct, answer.
 */
public class TypeHierarchyMemoTests {

	private IProject project;

	@Before
	public void setUp() throws CoreException {
		project = TestUtils.createProject("TypeHierarchyMemoTests");
		TestUtils.setProjectPHPVersion(project, PHPVersion.getLatestVersion());
		TestUtils.createFile(project, "I.php", "<?php\ninterface I { function i(); }\n");
		TestUtils.createFile(project, "T.php", "<?php\ntrait T { abstract function t(); function u() {} }\n");
		TestUtils.createFile(project, "Base.php",
				"<?php\nabstract class Base implements I { use T; abstract function b(); function __construct() {} }\n");
		TestUtils.createFile(project, "Mid.php", "<?php\nabstract class Mid extends Base { function i() {} }\n");
		TestUtils.createFile(project, "Good.php",
				"<?php\nclass Good extends Mid { function b() {} function t() {} }\n");
		TestUtils.createFile(project, "Bad.php", "<?php\nclass Bad extends Mid {}\n");
		TestUtils.createFile(project, "Bad2.php", "<?php\nclass Bad2 extends Base { function b() {} }\n");
		TestUtils.waitForIndexer();
		TestUtils.waitForAutoBuild();
	}

	@After
	public void tearDown() {
		TestUtils.deleteProject(project);
	}

	@Test
	public void sharedMemoGivesTheSameAnswersAsNoMemo() throws Exception {
		TypeHierarchyMemo memo = new TypeHierarchyMemo();
		// twice, so the second round is answered from the memo
		for (int round = 0; round < 2; round++) {
			for (String name : new String[] { "Good", "Bad", "Bad2" }) {
				IType type = type(name);
				assertEquals(name + " round " + round, names(PHPModelUtils.getUnimplementedMethods(type, null, null)),
						names(PHPModelUtils.getUnimplementedMethods(type, null, memo, null)));
			}
		}
		assertEquals(new TreeSet<>(), names(PHPModelUtils.getUnimplementedMethods(type("Good"), null, memo, null)));
		assertFalse(names(PHPModelUtils.getUnimplementedMethods(type("Bad"), null, memo, null)).isEmpty());
	}

	@Test
	public void buildReportsEachClassSeparately() throws Exception {
		project.build(IncrementalProjectBuilder.FULL_BUILD, null);
		TestUtils.waitForAutoBuild();

		assertEquals(List.of(), mustImplement("Good"));
		assertEquals(expectedMessages("Bad"), mustImplement("Bad"));
		assertEquals(expectedMessages("Bad2"), mustImplement("Bad2"));
		assertFalse(mustImplement("Bad").isEmpty());
		assertFalse(mustImplement("Bad2").isEmpty());
	}

	private IType type(String name) {
		ISourceModule module = DLTKCore.createSourceModuleFrom(project.getFile(name + ".php"));
		return module.getType(name);
	}

	private static TreeSet<String> names(IMethod[] methods) {
		TreeSet<String> names = new TreeSet<>();
		for (IMethod method : methods) {
			names.add(method.getParent().getElementName() + "::" + method.getElementName());
		}
		return names;
	}

	/** The methods the check would report for this class, computed without memo. */
	private List<String> expectedMessages(String name) throws Exception {
		List<String> expected = new ArrayList<>();
		for (String method : names(PHPModelUtils.getUnimplementedMethods(type(name), null, null))) {
			if (!method.startsWith(name + "::")) {
				expected.add(method.substring(method.indexOf("::") + 2));
			}
		}
		expected.sort(null);
		return expected;
	}

	/** Names of the methods reported as "must implement" on the class's file. */
	private List<String> mustImplement(String name) throws CoreException {
		IFile file = project.getFile(name + ".php");
		List<String> methods = new ArrayList<>();
		for (IMarker marker : file.findMarkers(PHPProblemIdentifier.MARKER_TYPE_ID, true, IResource.DEPTH_ZERO)) {
			String message = marker.getAttribute(IMarker.MESSAGE, "");
			if (message.contains("must implement the inherited abstract method")) {
				// "... method Base::b()" -> "b"
				String label = message.substring(message.lastIndexOf("::") + 2);
				methods.add(label.substring(0, label.indexOf('(')));
			}
		}
		methods.sort(null);
		return methods;
	}
}
