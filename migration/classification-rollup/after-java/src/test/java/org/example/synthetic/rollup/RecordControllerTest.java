package org.example.synthetic.rollup;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class RecordControllerTest extends PostgresTestBase {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void httpWritesRollUpAndRejectionsAre422() throws Exception {
        jdbc.update("TRUNCATE record");
        mvc.perform(put("/records/TOP").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"marking\":\"LEVEL-1\",\"rollupMarking\":\"LEVEL-4\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rollupMarking").value("LEVEL-1"));
        mvc.perform(put("/records/KID").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":\"TOP\",\"marking\":\"LEVEL-3\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/records/TOP")).andExpect(jsonPath("$.rollupMarking").value("LEVEL-3"));
        mvc.perform(put("/records/KID").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentId\":\"TOP\",\"marking\":\"LEVEL-9\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ROLLUP-BADMARKING"));
        mvc.perform(delete("/records/KID")).andExpect(status().isNoContent());
        mvc.perform(get("/records/TOP")).andExpect(jsonPath("$.rollupMarking").value("LEVEL-1"));
        mvc.perform(get("/records/KID")).andExpect(status().isNotFound());
    }
}
