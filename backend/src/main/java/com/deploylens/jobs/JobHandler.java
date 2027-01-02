package com.deploylens.jobs;

/** Handles one type of job. Must be safe to run twice: the queue delivers at least once. */
public interface JobHandler {

    String type();

    void handle(Job job);
}
