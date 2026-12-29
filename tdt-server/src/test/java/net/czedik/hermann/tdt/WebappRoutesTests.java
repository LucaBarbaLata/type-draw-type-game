package net.czedik.hermann.tdt;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.context.WebApplicationContext;

/** Every route of the webapp (see App.tsx) has to survive a page reload, which asks the server for it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT) // the websocket needs a real server
class WebappRoutesTests {

    @Autowired
    private WebApplicationContext context;

    @ParameterizedTest
    @ValueSource(strings = { "/new", "/join", "/server-browser", "/g/abcde", "/g/abcde/gallery" })
    void routeIsServedByTheWebapp(String route) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        mockMvc.perform(get(route)).andExpect(forwardedUrl("/"));
    }
}
