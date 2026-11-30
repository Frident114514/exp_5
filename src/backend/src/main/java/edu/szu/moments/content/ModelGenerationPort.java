package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.GeneratedContent;

public interface ModelGenerationPort {
    GeneratedContent generate(String text);
}
