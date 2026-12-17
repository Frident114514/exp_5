package edu.szu.moments.interaction;

import java.util.List;
import java.util.Map;
import java.util.Set;
import edu.szu.moments.interaction.InteractionModels.CommentImage;

public interface CommentImages {
    List<CommentImage> bind(long actor, long comment, List<Long> ids);
    Map<Long, List<CommentImage>> load(Set<Long> comments);
}
