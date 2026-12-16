/*******************************************************************************
 * Copyright (c) 2017 Alex Xu and others.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 * 
 * Contributors:
 *     Alex Xu - initial API and implementation
 *******************************************************************************/
package org.eclipse.php.internal.core.builder;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExecutableExtension;
import org.eclipse.dltk.ast.declarations.ModuleDeclaration;
import org.eclipse.dltk.core.IModelElement;
import org.eclipse.dltk.core.IScriptProject;
import org.eclipse.dltk.core.ISourceModule;
import org.eclipse.dltk.core.builder.AbstractBuildParticipantType;
import org.eclipse.dltk.core.builder.IBuildContext;
import org.eclipse.dltk.core.builder.IBuildParticipant;
import org.eclipse.dltk.internal.core.ModelManager;
import org.eclipse.php.internal.core.PHPCorePlugin;
import org.eclipse.php.internal.core.compiler.ast.visitor.ValidatorVisitor;
import org.eclipse.php.internal.core.typeinference.TypeHierarchyMemo;
import org.eclipse.php.internal.core.typeinference.TypeLookupCache;

public class ValidatorBuildParticipantFactory extends AbstractBuildParticipantType implements IExecutableExtension {

	private String natureId = null;

	@Override
	public IBuildParticipant createBuildParticipant(IScriptProject project) throws CoreException {
		if (natureId != null) {
			return new ValidatorBuildParticipant(project);
		}
		return null;
	}

	@Override
	public void setInitializationData(IConfigurationElement config, String propertyName, Object data)
			throws CoreException {
		natureId = config.getAttribute("nature"); //$NON-NLS-1$
	}

	private static class ValidatorBuildParticipant implements IBuildParticipant {

		/**
		 * Participants are created for each build (or reconcile) and shared by
		 * its worker threads, so this lives exactly as long as one build.
		 */
		private final TypeHierarchyMemo hierarchyMemo = new TypeHierarchyMemo();
		private final IScriptProject project;
		private final TypeLookupCache lookupCache;

		ValidatorBuildParticipant(IScriptProject project) {
			this.project = project;
			lookupCache = new TypeLookupCache(project);
		}

		@Override
		public void build(IBuildContext context) throws CoreException {
			if (!isValidatorEnabled(context)) {
				return;
			}
			try {
				ModelManager.getModelManager().getIndexManager().waitUntilReady();
				context.set(ValidatorVisitor.TYPE_HIERARCHY_MEMO, hierarchyMemo);
				ISourceModule module = context.getSourceModule();
				if (module != null && project.equals(module.getScriptProject())) {
					context.set(ValidatorVisitor.TYPE_LOOKUP_CACHE, lookupCache);
				}
				ModuleDeclaration moduleDeclaration = getModuleDeclaration(context);
				if (moduleDeclaration != null) {
					moduleDeclaration.traverse(new ValidatorVisitor(context));
				}
			} catch (Exception e) {
				PHPCorePlugin.log(e);
			}
		}

		private ModuleDeclaration getModuleDeclaration(IBuildContext context) {
			return (ModuleDeclaration) context.get(IBuildContext.ATTR_MODULE_DECLARATION);
		}

		private boolean isValidatorEnabled(IBuildContext context) throws CoreException {
			if (Boolean.TRUE.equals(context.get(ParserBuildParticipantFactory.IN_LIBRARY_FOLDER))) {
				return false;
			}
			if (context.getModelElement() != null) {
				IModelElement module = context.getModelElement();
				if (module.isReadOnly() || module.getScriptProject() == null
						|| !module.getScriptProject().isOnBuildpath(module)) {
					return false;
				}
			}
			return true;
		}

	}

}
