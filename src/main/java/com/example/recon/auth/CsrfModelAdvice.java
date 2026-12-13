package com.example.recon.auth;

import com.example.recon.dashboard.DashboardViewController;
import com.example.recon.mismatch.MismatchViewController;
import com.example.recon.web.OperationViewController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** 화면 공통 값: 로그아웃 폼의 CSRF 토큰, ADMIN 여부(#98), 현재 메뉴(#98). */
@ControllerAdvice(assignableTypes = {MismatchViewController.class, DashboardViewController.class,
        OperationViewController.class})
public class CsrfModelAdvice {

    @ModelAttribute
    public void common(CsrfToken token, HttpServletRequest request, Model model) {
        String path = request.getRequestURI();
        model.addAttribute("csrf", token);
        model.addAttribute("isAdmin", request.isUserInRole("ADMIN"));
        model.addAttribute("navDashboard", path.startsWith("/dashboard"));
        model.addAttribute("navMismatches", path.startsWith("/mismatches"));
        model.addAttribute("navJobs", path.startsWith("/jobs"));
        model.addAttribute("navUpload", path.startsWith("/upload"));
    }
}
