package com.flatide.teebox;

import com.flatide.propertee2.module.ModuleRequest;
import com.flatide.propertee2.module.ModuleResolutionException;
import com.flatide.propertee2.module.ModuleResolver;
import com.flatide.propertee2.module.ModuleSource;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Maps a ProperTee module id directly to a TeeBox scriptId and pins its resolved version. One resolver
 * serves one run: its observers hear of each script version once, though {@code util.file} and
 * {@code util.file.2}, imported by different scripts of the run, can be the same one.
 */
final class TeeBoxModuleResolver implements ModuleResolver {
    private final ScriptRegistry registry;
    private final Consumer<ResolvedModuleInfo> observer;
    private final BiConsumer<String, String> sourceObserver;
    private final Set<String> observed = new HashSet<String>();
    private final String entryId;
    private final String entrySource;

    TeeBoxModuleResolver(ScriptRegistry registry, Consumer<ResolvedModuleInfo> observer) {
        this(registry, observer, null, null, null);
    }

    /**
     * @param entryId the script being run, {@code scriptId@version}: a module that imports it gets
     *     {@code entrySource}, the text being run, so that the engine sees the circle. The stored text
     *     can be another one, as when the debugger runs an unsaved edit.
     */
    TeeBoxModuleResolver(ScriptRegistry registry, Consumer<ResolvedModuleInfo> observer,
                         BiConsumer<String, String> sourceObserver, String entryId, String entrySource) {
        this.registry = registry;
        this.observer = observer;
        this.sourceObserver = sourceObserver;
        this.entryId = entryId;
        this.entrySource = entrySource;
    }

    @Override public ModuleSource resolve(ModuleRequest request) {
        try {
            ScriptRegistry.ResolvedScript resolved = registry.resolve(request.moduleId(),
                    request.version() == null ? null : String.valueOf(request.version()));
            int version;
            try {
                version = Integer.parseInt(resolved.version);
            } catch (NumberFormatException e) {
                throw new ModuleResolutionException("TeeBox module version is not numeric: "
                        + resolved.displayPath);
            }
            boolean first = observed.add(resolved.displayPath);
            if (first && observer != null) {
                ResolvedModuleInfo info = new ResolvedModuleInfo();
                info.scriptId = resolved.scriptId;
                info.version = resolved.version;
                info.sha256 = resolved.sha256;
                observer.accept(info);
            }
            ModuleSource source = new ModuleSource(
                    resolved.scriptId, version, resolved.displayPath,
                    resolved.displayPath.equals(entryId) ? entrySource : resolved.source);
            if (first && sourceObserver != null) {
                sourceObserver.accept(source.sourceId(), source.source());
            }
            return source;
        } catch (ModuleResolutionException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ModuleResolutionException(e.getMessage(), e);
        }
    }
}
