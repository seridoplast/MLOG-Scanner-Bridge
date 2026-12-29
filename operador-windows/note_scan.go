package main

import "strings"

// A conservative fallback for zero-padded numeric note labels. Screen-based
// classification remains valid; do not promote a valid standard GTIN product.
func paddedNote(code string) bool {
	if len(code) < 6 || len(code) > 32 || code[:5] != "00000" {
		return false
	}
	nonzero := false
	for _, c := range code {
		if c < '0' || c > '9' {
			return false
		}
		if c != '0' {
			nonzero = true
		}
	}
	if !nonzero {
		return false
	}
	switch len(code) {
	case 8, 12, 13, 14:
		sum := 0
		weight := 3
		for i := len(code) - 2; i >= 0; i-- {
			sum += int(code[i]-'0') * weight
			weight = 4 - weight
		}
		if (10-sum%10)%10 == int(code[len(code)-1]-'0') {
			return false
		}
	}
	return true
}
func classifyNoteScan(e ProductivityEvent) ProductivityEvent {
	if e.Kind == "product" && paddedNote(e.Code) {
		e.Kind = "note"
		e.Order = ""
	}
	return e
}

// Match numeric identifiers that differ only in leading zeroes, without
// equating unrelated alphanumeric note and order identifiers.
func sameNoteCode(a, b string) bool {
	if a == b {
		return true
	}
	if a == "" || b == "" {
		return false
	}
	for _, c := range a + b {
		if c < '0' || c > '9' {
			return false
		}
	}
	return strings.TrimLeft(a, "0") == strings.TrimLeft(b, "0")
}
