package com.example.stock.filing.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record AskRequest(@NotBlank @Size(max = 500) String question,
                         @Pattern(regexp = "^[A-Za-z.]{1,10}$") String symbol,
                         @Pattern(regexp = "^(10-K|10-Q|8-K)(/A)?$") String form,
                         LocalDate from,
                         LocalDate to) {
}
