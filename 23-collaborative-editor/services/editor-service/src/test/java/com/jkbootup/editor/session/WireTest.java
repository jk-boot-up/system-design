package com.jkbootup.editor.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.editor.core.Id;
import com.jkbootup.editor.core.Op;
import com.jkbootup.editor.core.Side;
import com.jkbootup.editor.core.Update;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WireTest {

    @Test
    void anUpdateIsReadAsItWasWritten() {
        var m = Wire.parse("{\"type\":\"update\",\"site\":3,\"ops\":[[0,7,1,2,\"a\\\"b\"],[2,10,1,0,2,3,7,1]]}");
        Update u = Update.of(3, new Op.Insert(7, new Id(1, 2), Side.LEFT, "a\"b"), new Op.Delete(10, List.of(new Op.Range(1, 0, 2), new Op.Range(3, 7, 1))));
        assertThat(m).isEqualTo(new Wire.FromClient.Edit(u));
        assertThat(Wire.item(9, u)).isEqualTo("{\"seq\":9,\"site\":3,\"ops\":[[0,7,1,2,\"a\\\"b\"],[2,10,1,0,2,3,7,1]]}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "nonsense", "[]", "{}", "{\"type\":\"other\"}",
        "{\"type\":\"update\",\"site\":0,\"ops\":[[1,0,0,0,\"a\"]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[7]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[1,0,0,0,\"\"]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[1,-1,0,0,\"a\"]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[1,2147483647,0,0,\"a\"]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[1,0,0,0,\"a\"],[1,5,0,0,\"a\"]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[2,0,1,0]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[2,0,1,0,0]]}",
        "{\"type\":\"update\",\"site\":1,\"ops\":[[2,0,1,2147483647,5]]}",
        "{\"type\":\"presence\",\"anchor\":[1],\"head\":null}"})
    void whatDoesNotFollowTheProtocolIsRefused(String message) {
        assertThatThrownBy(() -> Wire.parse(message)).isInstanceOf(Wire.BadMessageException.class);
    }
}
