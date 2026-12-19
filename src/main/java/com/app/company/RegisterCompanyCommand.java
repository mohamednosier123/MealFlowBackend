package com.app.company;

public record RegisterCompanyCommand(String companyName, String adminFullName, String adminEmail, String adminPassword) {}
