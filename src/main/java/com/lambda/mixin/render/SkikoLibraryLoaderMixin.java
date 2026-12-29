/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.lambda.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.jetbrains.skiko.LibraryLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.tukaani.xz.XZInputStream;

import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipInputStream;

@Mixin(value = LibraryLoader.class, remap = false)
public class SkikoLibraryLoaderMixin {
	@WrapOperation(method = "unpackIfNeeded", at = @At(value = "INVOKE", target = "Ljava/lang/Class;getResourceAsStream(Ljava/lang/String;)Ljava/io/InputStream;"))
	private InputStream openPackedNative(Class<?> owner, String path, Operation<InputStream> original) throws IOException {
		InputStream packed = original.call(owner, "/natives.zip.xz");
		if (packed == null) return original.call(owner, path);
		ZipInputStream natives = new ZipInputStream(new XZInputStream(packed));
		while (!natives.getNextEntry().getName().equals(path.substring(1)));
		return natives;
	}
}
