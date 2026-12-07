package model;

/** A stored portrait: its bytes and the content type to serve them with. */
public record Portrait(byte[] bytes, String contentType) { }
