package io.github.sudoitir.rahdar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.app.RahdarFeatures;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The cluster features the modules declare (ADR-0258) are one catalogue: no id twice, none outside the vocabulary. */
class ClusterFeatureCatalogTest {

    private static List<ClusterFeatureDef> declared() {
        List<ClusterFeatureDef> out = new ArrayList<>();
        for (FeatureDescriptor d : RahdarFeatures.descriptors()) {
            out.addAll(d.clusterFeatures());
        }
        return out;
    }

    @Test
    void noTwoModulesDeclareTheSameFeature() {
        Set<String> seen = new HashSet<>();
        List<String> twice = new ArrayList<>();
        for (ClusterFeatureDef def : declared()) {
            if (!seen.add(def.id())) {
                twice.add(def.id());
            }
        }
        assertThat(twice).isEmpty();
    }

    @Test
    void everyDeclaredIdIsInTheSharedVocabulary() throws IllegalAccessException {
        Set<String> vocabulary = new HashSet<>();
        for (Field f : ClusterFeatureIds.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == String.class) {
                vocabulary.add((String) f.get(null));
            }
        }
        assertThat(declared()).extracting(ClusterFeatureDef::id).allMatch(vocabulary::contains);
    }

    @Test
    void everyFeatureHasALabelAndAGroupTheSidebarKnows() {
        Set<String> groups = Set.of("observe", "messaging", "resources", "configuration", "activity");
        assertThat(declared()).allSatisfy(def -> {
            assertThat(def.label()).isNotBlank();
            assertThat(groups).contains(def.group());
        });
    }

    @Test
    void theCatalogueIsNotEmpty() {
        assertThat(declared()).hasSizeGreaterThan(40);
    }
}
