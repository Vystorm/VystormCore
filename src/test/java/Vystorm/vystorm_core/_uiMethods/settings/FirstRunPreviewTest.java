package Vystorm.vystorm_core._uiMethods.settings;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogResponseView;
import Vystorm.vystorm_core.main;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FirstRunPreviewTest {
    @Test void givenLargeSetupWhenPagingExpandingAndEditingThenEveryAnswerIsPreserved() {
        var viewer = mock(Player.class);
        var owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("Demo");
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        var editor = mock(ConfigEditorService.class);
        var shown = new AtomicReference<DialogRequest>();
        var dialogs = api.dialogs();
        doAnswer(call -> { shown.set(call.getArgument(2)); return null; })
                .when(dialogs).open(nullable(Plugin.class), eq(viewer), any(DialogRequest.class));
        var questions = new ArrayList<SetupDefinition.Question>();
        var answers = new LinkedHashMap<String, String>();
        for (int i = 0; i < 21; i++) {
            String id = "field-" + i;
            questions.add(new SetupDefinition.Question(id, Map.of("en", id), SetupDefinition.Type.TEXT, null, List.of(),
                    new SetupDefinition.Target("config.yml", id), false, 0, 0));
            answers.put(id, id + "x".repeat(75));
        }
        try (var core = mockStatic(main.class); var configs = mockStatic(ConfigEditor.class)) {
            core.when(main::getApi).thenReturn(api);
            configs.when(ConfigEditor::service).thenReturn(editor);
            var definition = new SetupDefinition(Map.of(), questions);
            FirstRunSetup.preview(viewer, owner, definition, Map.of(), answers, 0);
            shown.get().buttons().get(8).action().accept(viewer, null);
            shown.get().buttons().get(9).action().accept(viewer, null);
            shown.get().buttons().get(4).action().accept(viewer, null);
            assertEquals(answers.get("field-20"), PlainTextComponentSerializer.plainText().serialize(shown.get().body().getLast().contents()));
            shown.get().buttons().getFirst().action().accept(viewer, null);
            shown.get().buttons().getLast().action().accept(viewer, null);
            shown.get().buttons().get(17).action().accept(viewer, null);
            assertEquals(answers.get("field-17"), shown.get().inputs().getFirst().initial());
            var response = mock(DialogResponseView.class);
            when(response.getText("value")).thenReturn("corrected");
            shown.get().buttons().getFirst().action().accept(viewer, response);
            assertEquals("corrected", answers.get("field-17"));
            assertEquals(21, answers.size());
            assertEquals("field-20" + "x".repeat(75), answers.get("field-20"));
        }
    }
}
