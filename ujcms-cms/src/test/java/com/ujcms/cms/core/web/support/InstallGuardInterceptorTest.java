package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.service.InstallService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstallGuardInterceptorTest {

    private static MockHttpServletResponse render(String contextPath) throws Exception {
        InstallService installService = mock(InstallService.class);
        when(installService.isInstalled()).thenReturn(false);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", contextPath + "/");
        req.setContextPath(contextPath);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertFalse(new InstallGuardInterceptor(installService).preHandle(req, resp, new Object()));
        return resp;
    }

    @Test
    void consoleLinkCarriesTheContextPath() throws Exception {
        MockHttpServletResponse resp = render("/ujcms");
        assertEquals(503, resp.getStatus());
        assertTrue(resp.getContentAsString().contains("href=\"/ujcms/cp/\""), resp.getContentAsString());
    }

    @Test
    void rootDeployment_linksToCp() throws Exception {
        assertTrue(render("").getContentAsString().contains("href=\"/cp/\""));
    }
}
